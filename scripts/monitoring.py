"""End-to-end checks through the same authenticated Grafana endpoint as operators."""
import base64
import json
import re
import time
from pathlib import Path
from urllib.parse import urlencode
from urllib.request import Request, urlopen
from urllib.error import HTTPError

HOST = "http://localhost:3000"
PROM = "/api/datasources/proxy/uid/sf-prom/api/v1/"
TRACES = "/api/datasources/proxy/uid/sf-traces/api/traces/"


def password():
    return Path(".secrets/grafana.env").read_text().strip().split("=", 1)[1]


def read(path):
    auth = base64.b64encode(("admin:" + password()).encode()).decode()
    with urlopen(Request(HOST + path, headers={"Authorization": "Basic " + auth}), timeout=6) as response:
        return json.load(response)


def until(predicate, message):
    deadline = time.monotonic() + 45
    while time.monotonic() < deadline:
        if predicate():
            return
        time.sleep(1)
    raise AssertionError(message)


def alert(name, firing):
    def check():
        response = read(PROM + "alerts")
        assert response["status"] == "success"
        states = [item["state"] for item in response["data"]["alerts"]
                  if item["labels"]["alertname"] == name]
        return ("firing" in states) if firing else not states
    until(check, "Unexpected alert state for " + name)
    print("OK:", name, "firing" if firing else "resolved", flush=True)


def verify_trace(trace, retry=False):
    assert trace and re.fullmatch("[0-9a-f]{32}", trace)

    def complete():
        try:
            spans = read(TRACES + trace)["data"][0]["spans"]
        except HTTPError as error:
            if error.code != 404:
                raise
            return False
        by_name = {span["operationName"]: span for span in spans}
        names = ["api.request", "audit.publish", "audit.project"]
        if not all(name in by_name for name in names):
            return False
        producers = [span for span in spans if span["operationName"] == "audit.publish"]
        if retry and len(producers) < 2:
            return False
        for producer in producers:
            assert any(ref["spanID"] == by_name["api.request"]["spanID"] and ref["traceID"] == trace
                       for ref in producer["references"])
        assert any(ref["spanID"] in {p["spanID"] for p in producers} and ref["traceID"] == trace
                   for ref in by_name["audit.project"]["references"])
        assert all(span["traceID"] == trace for span in spans)
        # Jaeger's JSON endpoint maps the OTLP status to the older HTTP attribute.
        assert any(tag["key"] in ("http.status_code", "http.response.status_code") and str(tag["value"]) == "403"
                   for tag in by_name["api.request"]["tags"])
        for span in spans:
            for tag in span["tags"]:
                assert tag["key"] in {"http.status_code", "http.response.status_code", "span.kind", "internal.span.format",
                                      "otel.scope.name", "otel.scope.version", "otel.library.name",
                                      "otel.status_code", "error", "otel.library.version"}
        return True

    until(complete, "Missing parent-child correlation in Jaeger")
    print("OK: HTTP 403 -> PostgreSQL outbox -> Kafka producer -> consumer, same trace",
          "(including retry)" if retry else "", flush=True)


def value(expr):
    data = read(PROM + "query?" + urlencode({"query": expr}))["data"]["result"]
    assert len(data) <= 1
    return float(data[0]["value"][1]) if data else None


def verify_dashboard(browser, capture):
    expected = {"secureflow_audit_pending": 0, "secureflow_audit_processed": 12,
                "secureflow_vault_healthy": 1, "secureflow_vault_rotations": 1}
    until(lambda: all(value(k) == v for k, v in expected.items())
          and (value("secureflow_audit_duplicates") or 0) >= 1, "Metrics failed to converge")
    assert value('sum(http_server_requests_seconds_count{status="403",uri=~"/api/.*"})') >= 4
    dashboard = read("/api/dashboards/uid/sf-ops")["dashboard"]
    assert len(dashboard["panels"]) == 10
    for panel in dashboard["panels"]:
        for target in panel["targets"]:
            assert read(PROM + "query?" + urlencode({"query": target["expr"]}))["status"] == "success"
    page = browser.new_page(locale="es-PE", viewport={"width": 1550, "height": 1120})
    assert page.request.get(HOST + "/api/dashboards/uid/sf-ops").status == 401
    assert page.request.post(HOST + "/login", data={"user": "admin", "password": password()}).ok
    page.goto(HOST + "/d/sf-ops/secureflow?from=now-2m&to=now&kiosk")
    page.get_by_text("Verificada", exact=True).first.wait_for(timeout=30000)
    page.get_by_text("En línea", exact=True).first.wait_for()
    page.wait_for_timeout(1500)
    capture(page, "grafana")
    page.close()
    print("OK: Grafana login, 10 panels, HTTP 403s, 12 processed across both sites, 0 pending", flush=True)
