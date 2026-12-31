# Verificación de SecureFlow

[Inicio](../README.md) · [Arquitectura](arquitectura.md) · [Flujo de integración](../.github/workflows/ci.yml)

**31 de diciembre de 2026** · [Código e7be5b5](https://github.com/GianSandoval5/secureflow-architect/tree/e7be5b5889d3253e1f8fe7f55fdd0cf2269ecc71) · [GitHub Actions](https://github.com/GianSandoval5/secureflow-architect/actions/runs/52936585072)

## Qué se comprobó

| Prueba | Resultado | Evidencia |
| --- | --- | --- |
| API con Java 21 | 16 casos aprobados, cero fallos y cero omitidos | [JUnit y MockMvc](https://github.com/GianSandoval5/secureflow-architect/actions/runs/52936585072/job/163892138323) |
| JaCoCo local | 100 de 105 líneas cubiertas (95,24 %) y 33 de 41 ramas (80,49 %). El mínimo de líneas en CI es 85 % | [Informe de CI](https://github.com/GianSandoval5/secureflow-architect/actions/runs/52936585072/artifacts/18317678893) |
| Web con Node 24 | Compilación Angular aprobada y cero vulnerabilidades notificadas por npm audit en esta ejecución | [Registro de compilación](https://github.com/GianSandoval5/secureflow-architect/actions/runs/52936585072/job/163892138037) |
| Navegador | Cuatro usuarios ficticios, dos sedes, dos ingresos del supervisor y ocho eventos en Piura | [Guion de Playwright](../scripts/browser.py) |

Los tres trabajos finalizaron correctamente. La [integración en Docker Compose](https://github.com/GianSandoval5/secureflow-architect/actions/runs/52936585072/job/163892138222) repitió el recorrido en un entorno limpio de Ubuntu 24.04 y publicó [las capturas de Chromium](https://github.com/GianSandoval5/secureflow-architect/actions/runs/52936585072/artifacts/18318605267).

Las [pruebas de la API](../src/test/java/pe/secureflow/AccessTests.java) usan H2 en modo PostgreSQL, identidades simuladas de Spring Security y un reloj controlado. Entre otros casos, comprueban la lectura en el segundo 899, el bloqueo al segundo 900 y el conflicto entre aprobación y rechazo simultáneos. La cobertura indicada corresponde al código Java.

El recorrido local empleó Chromium, Keycloak 26.8.4 y PostgreSQL 16 en procesos independientes. El navegador inició sesión mediante el formulario real de Keycloak. El guion inscribió el segundo factor del supervisor, cerró la sesión y volvió a ingresar con un código nuevo.

## Capturas de la demo local

### 1. Lectura autorizada

Antes de aprobar, se rechazó la lectura. Tras aprobar, Ana consultó el lote de prueba.

![Analista con acceso vigente al informe de conciliaciones](img/analista.png)

### 2. Revocación y nueva solicitud

El supervisor revocó el permiso. La siguiente consulta de Ana se bloqueó sin cerrar su sesión. La solicitud de Diego en Lima quedó fuera de la bandeja de Piura.

![Supervisor con una solicitud pendiente y un acceso revocado](img/supervisor.png)

### 3. Auditoría

Tras el rechazo de la segunda solicitud, se comprobaron los ocho eventos de Piura en orden inverso. La prueba también comprueba que Diego no figure en el historial de Carla.

![Auditoría del ciclo de acceso en Piura](img/auditoria.png)

<details>
<summary>Ver auditoría en pantalla móvil</summary>

<img src="img/movil.png" width="390" alt="Vista de auditoría en Chromium a 390 píxeles de ancho">

</details>

## Cómo repetir las pruebas

Para repetir todo en un entorno aislado, abre [SecureFlow CI](https://github.com/GianSandoval5/secureflow-architect/actions/workflows/ci.yml) y usa **Run workflow** sobre `main`. Las ejecuciones que cambian solo Markdown o capturas se omiten en los envíos a esa rama. GitHub conserva los reportes y capturas por tiempo limitado.

**Terminal nueva, raíz del proyecto**. Con Maven 3.9, Java 21 y Node 24 puedes validar por separado la API y la web.

```sh
mvn clean verify
(cd frontend && npm ci && npm run build && npm audit --audit-level=high)
```

El resumen de cobertura se encuentra en `target/site/jacoco/index.html`. Los XML de JUnit quedan en `target/surefire-reports`.

**Prueba de navegador en una instancia desechable**. El guion registra un autenticador temporal para Bruno y crea datos persistentes. Nunca lo apuntes a la demo que utilizas habitualmente. Detén primero esa demo con `docker compose down` y verifica que los puertos 8080 y 8180 estén libres. En una terminal nueva, desde la raíz, ejecuta lo siguiente en macOS o Linux.

```sh
python3 scripts/setup.py
python3 -m venv .venv
source .venv/bin/activate
python -m pip install playwright==1.56.0 pyotp==2.9.0
python -m playwright install --only-shell chromium
proyecto="secureflow-test-$(date +%s)"
docker compose -p "$proyecto" up -d --build
curl -fsS --retry 45 --retry-all-errors --retry-delay 2 http://localhost:8080/actuator/health
curl -fsS --retry 45 --retry-all-errors --retry-delay 2 http://localhost:8180/realms/secureflow >/dev/null
SF_DISPOSABLE=1 python scripts/browser.py
```

Las capturas aparecen en `test-results/`. Para eliminar solo los volúmenes de la prueba, en esa misma terminal comprueba que `echo "$proyecto"` muestre el nombre temporal y ejecuta `docker compose -p "$proyecto" down -v`. Las credenciales y las semillas TOTP no forman parte de las evidencias.
