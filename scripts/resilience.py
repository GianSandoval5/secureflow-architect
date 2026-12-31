"""Exercise only the throwaway Compose project created by SecureFlow CI."""
import os
import subprocess
import time

from playwright.sync_api import expect


def refresh_until(page, predicate, timeout=75):
    end = time.monotonic() + timeout
    refresh = page.get_by_role("button", name="↻ Actualizar", exact=True)
    while time.monotonic() < end:
        refresh.click()
        expect(refresh).to_be_enabled()
        if predicate():
            return
        time.sleep(1)
    raise AssertionError("Event dashboard did not converge: " + page.locator("main").inner_text())


def counts(page):
    return page.locator(".stream-stats strong").all_inner_texts()


def source(page):
    return page.locator(".cache").get_attribute("data-source", timeout=4000)


def total(page):
    return sum(int(v) for v in page.locator(".metric b").all_inner_texts())


def verify_dashboard(page, capture):
    page.set_viewport_size({"width": 1360, "height": 945})
    page.get_by_role("button", name="Eventos", exact=True).click()
    refresh_until(page, lambda: counts(page) == ["10", "10", "0"] and source(page) == "REDIS")
    assert total(page) == 10
    expect(page.locator(".metric").first).to_contain_text("Lectura bloqueada")
    capture(page, "eventos")
    page.set_viewport_size({"width": 390, "height": 844})
    capture(page, "eventos-movil")
    page.set_viewport_size({"width": 1360, "height": 945})
    print("OK: Piura 10/10 processed, Lima excluded, Redis cache hit", flush=True)


def exercise(page, analyst, capture, control, replay):
    control("pause")
    try:
        with analyst.expect_response(lambda r: r.url.endswith("/api/reconciliation")) as blocked:
            analyst.get_by_role("button", name="Abrir informe ↗", exact=True).click()
        trace = blocked.value.headers.get("x-trace-id")
        expect(analyst.get_by_role("alert")).to_contain_text("Acceso denegado")
        refresh_until(page, lambda: counts(page) == ["11", "10", "1"] and source(page) == "FALLBACK")
        assert total(page) == 10
        capture(page, "contingencia")
        print("OK: Kafka and Redis paused, permission denied, audit persisted, 1 pending, PostgreSQL fallback", flush=True)
        # Keep the broker unavailable until the initial send has timed out.
        import monitoring
        monitoring.alert("SecureFlowAuditBacklog", True)
        monitoring.until(lambda: (monitoring.value("secureflow_audit_retried") or 0) >= 1,
                         "No retry observed while Kafka was paused")
    finally:
        control("unpause")
    refresh_until(page, lambda: counts(page) == ["11", "11", "0"] and source(page) == "REDIS")
    assert total(page) == 11
    monitoring.alert("SecureFlowAuditBacklog", False)
    monitoring.verify_trace(trace, retry=True)
    print("OK: services recovered, 11/11 processed, Redis serving the new version", flush=True)
    before = int(page.locator('[data-test="duplicates"]').inner_text())
    replay()
    refresh_until(page, lambda: int(page.locator('[data-test="duplicates"]').inner_text()) > before)
    assert counts(page) == ["11", "11", "0"] and total(page) == 11
    capture(page, "recuperacion")
    print("OK: same event delivered again, aggregate still 11", flush=True)


def isolated_compose():
    if (os.getenv("GITHUB_ACTIONS") != "true" or os.getenv("SF_DISPOSABLE") != "1"
            or os.getenv("COMPOSE_PROJECT_NAME") != "secureflow-ci"):
        raise RuntimeError("Fault injection requires the isolated SecureFlow CI project")
    return ["docker", "compose", "-p", "secureflow-ci"]


def exercise_vault(page, capture, control):
    rotations = page.locator('[data-test="rotations"]')
    before = int(rotations.inner_text())
    control("pause")
    try:
        refresh_until(page, lambda: page.locator(".credentials.degraded").count() == 1, 35)
        assert int(rotations.inner_text()) == before
        capture(page, "vault-pausa")
        import monitoring
        monitoring.alert("SecureFlowVaultUnavailable", True)
    finally:
        control("unpause")
    control("rotate")
    refresh_until(page, lambda: int(rotations.inner_text()) == before + 1, 45)
    expect(page.locator(".credentials")).to_contain_text("Vault verificado")
    expect(page.locator(".security-stats strong")).to_have_text(["3", "1", "1"])
    monitoring.alert("SecureFlowVaultUnavailable", False)
    print("OK: Vault paused, SQL available, rotation applied in the same API process", flush=True)


def vault_faults(page, capture):
    compose = isolated_compose()

    def control(command):
        args = (["exec", "-T", "vault", "sh", "/bootstrap/rotate.sh"]
                if command == "rotate" else [command, "vault"])
        subprocess.run([*compose, *args], check=True, timeout=30)

    exercise_vault(page, capture, control)


def docker_faults(page, analyst, capture):
    compose = isolated_compose()

    def control(command):
        subprocess.run([*compose, command, "kafka", "redis"], check=True, timeout=30)

    def replay():
        # Event 1 is the first denied read by Ana in this freshly initialized test.
        subprocess.run([
            *compose, "exec", "-T", "kafka", "/opt/kafka/bin/kafka-console-producer.sh",
            "--bootstrap-server", "kafka:9092", "--topic", "secureflow.audit.v1",
            "--property", "parse.key=true", "--property", "key.separator=:",
        ], input=b"piura:1\n", check=True, timeout=45)

    exercise(page, analyst, capture, control, replay)
