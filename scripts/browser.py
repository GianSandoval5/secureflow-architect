"""End-to-end check. Use only with a NEW isolated Compose project and fresh users."""
import os
import time
from pathlib import Path

import pyotp
from playwright.sync_api import expect, sync_playwright

if os.getenv("SF_DISPOSABLE") != "1":
    raise SystemExit("Set SF_DISPOSABLE=1 only on a new throwaway stack. This enrolls MFA.")
secrets = dict(line.split("=", 1) for line in Path(".env").read_text().splitlines()
               if line.startswith("SF_"))
out = Path("test-results")
out.mkdir(exist_ok=True)
expect.set_options(timeout=18000)
errors = []


def click(page, name):
    page.get_by_role("button", name=name, exact=True).click()


def login(name):
    page = browser.new_page(viewport={"width": 1360, "height": 860}, locale="es-PE")
    page.on("pageerror", lambda exc: errors.append(type(exc).__name__))
    page.goto("http://localhost:8080/")
    click(page, "Ingresar con Keycloak →")
    page.locator("#username").fill(name)
    page.locator("#password").fill(secrets[f"SF_{name.upper()}_PASSWORD"])
    page.locator("#kc-login").click()
    if name == "bruno":
        page.locator("#mode-manual").click()
        key = "".join(page.locator("#kc-totp-secret-key").inner_text().split())
        if time.time() % 30 > 26:
            time.sleep(4)
        page.locator("#totp").fill(pyotp.TOTP(key).now())
        page.locator("#userLabel").fill("E2E")
        page.locator("#saveTOTPBtn").click()
        expect(page.locator(".account strong")).to_have_text(name)
        click(page, "Cerrar sesión ↗")
        click(page, "Ingresar con Keycloak →")
        page.locator("#username").fill(name)
        page.locator("#password").fill(secrets["SF_BRUNO_PASSWORD"])
        page.locator("#kc-login").click()
        page.locator("#otp").wait_for()
        # Use a fresh time window after enrollment.
        time.sleep(31 - time.time() % 30)
        page.locator("#otp").fill(pyotp.TOTP(key).now())
        page.locator("#kc-login").click()
    expect(page.locator(".account strong")).to_have_text(name)
    print("Login OK", name, flush=True)
    return page


def request(page, purpose):
    page.get_by_label("Motivo").fill(purpose)
    click(page, "Solicitar acceso")
    expect(page.locator(".tag").first).to_have_text("Pendiente")


def capture(page, name):
    assert page.evaluate("document.documentElement.scrollWidth <= innerWidth")
    page.mouse.move(0, 0)
    page.screenshot(path=out / (name + ".png"), full_page=True)


with sync_playwright() as pw:
    browser = pw.chromium.launch()
    ana = login("ana")
    with ana.expect_response(lambda r: r.url.endswith("/api/reconciliation")) as blocked:
        click(ana, "Abrir informe ↗")
    trace = blocked.value.headers.get("x-trace-id")
    expect(ana.get_by_role("alert")).to_contain_text("Acceso denegado")
    request(ana, "Validar diferencias del cierre de caja")
    diego = login("diego")
    request(diego, "Revisar movimientos de Lima")
    bruno = login("bruno")
    expect(bruno.locator(".row")).to_have_count(1)
    expect(bruno.locator(".row")).to_contain_text("Validar diferencias")
    click(bruno, "Aprobar")
    expect(bruno.locator(".tag")).to_have_text("Aprobada")
    click(ana, "↻ Actualizar")
    expect(ana.locator(".tag").first).to_have_text("Aprobada")
    other = login("ana")
    rejected = []
    other.on("response", lambda response: rejected.append(response.status)
             if "/api/" in response.url and response.status == 401 else None)
    with ana.expect_response(lambda r: r.url.endswith("/api/reconciliation")) as refusal:
        click(ana, "Abrir informe ↗")
    assert refusal.value.status == 403 and refusal.value.headers.get("x-policy-reason") == "MULTIPLE_SESSIONS"
    expect(ana.get_by_role("alert")).to_contain_text("varias sesiones")
    expect(ana.locator(".report")).not_to_contain_text("SF-2048")
    click(ana, "Políticas")
    expect(ana.locator('[data-test="restriction"]')).to_contain_text("varias sesiones")
    capture(ana, "politica")
    ana.set_viewport_size({"width": 390, "height": 844})
    capture(ana, "politica-movil")
    ana.set_viewport_size({"width": 1360, "height": 860})
    click(ana, "Revisar sesiones")
    expect(ana.locator(".device")).to_have_count(2)
    capture(ana, "sesiones")
    click(ana, "Cerrar otra sesión")
    click(ana, "Cancelar")
    expect(ana.locator(".device")).to_have_count(2)
    click(ana, "Cerrar otra sesión")
    click(ana, "Confirmar cierre")
    expect(ana.locator(".device")).to_have_count(1)
    print("OK: Keycloak remote close", flush=True)
    if other.locator(".account").count():
        click(other, "↻ Actualizar")
    expect(other.locator(".welcome button")).to_be_enabled()
    assert rejected, "The closed session must receive HTTP 401"
    click(other, "Ingresar con Keycloak →")
    expect(other.locator("#username")).to_be_visible()
    print("OK: closed browser must authenticate again", flush=True)
    click(ana, "Solicitudes")
    expect(ana.locator(".tag").first).to_have_text("Aprobada")
    click(ana, "Abrir informe ↗")
    expect(ana.locator(".report")).to_contain_text("SF-2048")
    print("OK: second session blocked approved grant, same grant usable after remote close", flush=True)
    capture(ana, "analista")
    click(bruno, "Revocar")
    expect(bruno.locator(".tag")).to_have_text("Revocada")
    click(ana, "Abrir informe ↗")
    expect(ana.get_by_role("alert")).to_contain_text("Acceso denegado")
    expect(ana.locator(".report")).not_to_contain_text("SF-2048")
    click(ana, "↻ Actualizar")
    request(ana, "Comprobar operaciones pendientes de abono")
    click(bruno, "↻ Actualizar")
    expect(bruno.locator(".row")).to_have_count(2)
    capture(bruno, "supervisor")
    click(bruno, "Rechazar")
    expect(bruno.locator(".tag").first).to_have_text("Rechazada")
    carla = login("carla")
    expect(carla.locator(".row")).to_have_count(10)
    expect(carla.locator("main")).to_contain_text("Varias sesiones activas")
    expect(carla.locator("main")).not_to_contain_text("diego")
    expect(carla.locator(".row b")).to_have_text([
        "Rechazada", "Solicitud creada", "Lectura bloqueada", "Revocada",
        "Lectura permitida", "Cierre remoto", "Lectura bloqueada", "Aprobada", "Solicitud creada", "Lectura bloqueada"])
    capture(carla, "auditoria")
    carla.set_viewport_size({"width": 390, "height": 844})
    capture(carla, "movil")
    carla.set_viewport_size({"width": 1360, "height": 860})
    click(carla, "Seguridad")
    expect(carla.locator(".incident")).to_have_count(1)
    expect(carla.locator(".incident")).to_contain_text("ana · 3 lecturas bloqueadas")
    expect(carla.locator(".security-stats strong")).to_have_text(["3", "1", "1"])
    expect(carla.locator(".credentials")).to_contain_text("Vault verificado")
    if os.getenv("SF_FAULTS") == "1":
        from resilience import vault_faults
        vault_faults(carla, capture)
    capture(carla, "seguridad")
    carla.set_viewport_size({"width": 390, "height": 844})
    capture(carla, "seguridad-movil")
    click(carla, "Ver auditoría →")
    expect(carla.locator(".row")).to_have_count(10)
    expect(carla.locator(".row").nth(5)).to_contain_text("Cierre remoto")
    print("OK: site security alerts, metrics and audit", flush=True)
    from resilience import verify_dashboard, docker_faults
    verify_dashboard(carla, capture)
    if os.getenv("SF_FAULTS") == "1":
        docker_faults(carla, ana, capture)
        import monitoring
        monitoring.verify_trace(trace)
        monitoring.verify_dashboard(browser, capture)
    click(carla, "Cerrar sesión ↗")
    expect(carla.locator(".welcome button")).to_be_enabled()
    assert not errors, errors
    browser.close()
    print("OK: PKCE, TOTP enrollment, branch separation, approval, read, revocation, denial, audit, logout")
