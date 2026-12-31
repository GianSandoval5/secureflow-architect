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
    click(ana, "Abrir informe ↗")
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
    click(ana, "Abrir informe ↗")
    expect(ana.locator(".report")).to_contain_text("SF-2048")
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
    expect(carla.locator(".row")).to_have_count(8)
    expect(carla.locator("main")).not_to_contain_text("diego")
    expect(carla.locator(".row b")).to_have_text([
        "Rechazada", "Solicitud creada", "Lectura bloqueada", "Revocada",
        "Lectura permitida", "Aprobada", "Solicitud creada", "Lectura bloqueada"])
    capture(carla, "auditoria")
    carla.set_viewport_size({"width": 390, "height": 844})
    capture(carla, "movil")
    click(carla, "Cerrar sesión ↗")
    expect(carla.locator(".welcome button")).to_be_enabled()
    assert not errors, errors
    browser.close()
    print("OK: PKCE, TOTP enrollment, branch separation, approval, read, revocation, denial, audit, logout")
