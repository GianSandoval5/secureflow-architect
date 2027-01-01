"""Authenticated, read-only comparisons on the disposable CI stack after browser.py."""
import json
import os
import subprocess
import sys
import time
from http.client import HTTPConnection
from pathlib import Path

from playwright.sync_api import expect, sync_playwright

from report import PROFILES, render

HERE = Path(__file__).resolve().parent
RESULTS = Path("test-results/performance")


def auditor_sessions():
    """Use independent browser contexts for the synthetic auditor, never a password grant."""
    password = next(line.split("=", 1)[1] for line in Path(".env").read_text().splitlines()
                    if line.startswith("SF_CARLA_PASSWORD="))
    sessions = []
    with sync_playwright() as pw:
        browser = pw.chromium.launch()
        for _ in range(max(PROFILES.values())):
            page = browser.new_page()
            page.goto("http://localhost:8080/")
            page.get_by_role("button", name="Ingresar con Keycloak →").click()
            page.locator("#username").wait_for()
            if not page.url.startswith("http://localhost:8180/realms/secureflow/"):
                raise RuntimeError("Expected local Keycloak")
            page.locator("#username").fill("carla")
            page.locator("#password").fill(password)
            with page.expect_response("http://localhost:8080/api/me") as login:
                page.locator("#kc-login").click()
            response = login.value
            if response.status != 200 or response.json() != {
                    "role": "auditor", "name": "carla", "site": "piura"}:
                raise RuntimeError("Expected the disposable Piura auditor")
            auth = response.request.header_value("authorization")
            if not auth or not auth.startswith("Bearer ") or auth in sessions:
                raise RuntimeError("Expected distinct test sessions")
            expect(page.locator(".account strong")).to_have_text("carla")
            sessions.append(auth)
            page.close()
        browser.close()
    return sessions


def wait_for_cache(authorization):
    deadline = time.monotonic() + 15
    while time.monotonic() < deadline:
        connection = HTTPConnection("127.0.0.1", 8080, timeout=4)
        try:
            connection.request("GET", "/api/security/events", headers={"Authorization": authorization})
            response = connection.getresponse()
            if response.status != 200:
                raise RuntimeError(f"Cache probe returned {response.status}")
            data = json.load(response)
            if data["source"] == "REDIS" and data["status"]["processed"] == 11:
                return
        finally:
            connection.close()
        time.sleep(0.2)
    raise RuntimeError("Redis did not serve the expected snapshot within 15 seconds")


def measure(phase, sessions):
    # Pass only the temporary local sessions to the child. No account data in CLI arguments.
    env = {"PATH": os.environ["PATH"], "SF_DISPOSABLE": "1", "SF_PHASE": phase,
           "SF_SESSIONS": json.dumps(sessions[:PROFILES[phase]])}
    result = subprocess.run(["k6", "run", "--quiet", "--no-usage-report", str(HERE / "read.js")],
                            env=env, stdout=subprocess.PIPE, text=True, timeout=40)
    if result.stdout:
        report = json.loads(result.stdout)
        report["exit_code"] = result.returncode
        (RESULTS / f"{phase}.json").write_text(json.dumps(report, indent=2) + "\n")
        print(json.dumps(report), flush=True)
    result.check_returncode()
    if not result.stdout:
        raise RuntimeError("Missing k6 summary")
    return report


def exercise(run, control, ready):
    ready()
    reports = [run("baseline"), run("stress")]
    try:
        control("pause")
        reports.append(run("fallback"))
    finally:
        started = time.monotonic()
        control("unpause")
    ready()
    recovery_ms = round((time.monotonic() - started) * 1000)
    reports.append(run("recovered"))
    return reports, recovery_ms


def benchmark(control):
    RESULTS.mkdir(parents=True, exist_ok=True)
    sessions = auditor_sessions()
    reports, recovery = exercise(lambda phase: measure(phase, sessions), control,
                                 lambda: wait_for_cache(sessions[0]))
    print("First verified Redis hit after resume request (ms):", recovery)
    summary = {"commit": os.environ.get("GITHUB_SHA", "local"),
               "k6": subprocess.check_output(["k6", "version"], text=True).strip(),
               "recovery_ms": recovery, "profiles": reports}
    report = render(summary)
    (RESULTS / "report.md").write_text(report, encoding="utf-8")
    (RESULTS / "summary.json").write_text(json.dumps(summary, indent=2) + "\n")


if __name__ == "__main__":
    sys.path.insert(0, str(HERE.parent))
    from resilience import isolated_compose
    compose = isolated_compose()
    benchmark(lambda action: subprocess.run([*compose, action, "redis"], check=True, timeout=20))
