# Verificación de SecureFlow

[Inicio](../README.md) · [Arquitectura](arquitectura.md) · [Flujo de integración](../.github/workflows/ci.yml)

**31 de diciembre de 2026** · [Código 3d67698](https://github.com/GianSandoval5/secureflow-architect/tree/3d67698e0bd0c902f4e58fc32fdcdba4a9daf80a) · [GitHub Actions](https://github.com/GianSandoval5/secureflow-architect/actions/runs/53003123698)

## Verificación de la fase 2

| Prueba | Resultado | Evidencia |
| --- | --- | --- |
| API y cliente HTTP con Java 21 | 34 casos aprobados, cero fallos y cero omitidos | [JUnit y MockMvc](https://github.com/GianSandoval5/secureflow-architect/actions/runs/53003123698/job/164114047816) |
| JaCoCo local | 176 de 182 líneas cubiertas (96,70 %) y 59 de 71 ramas (83,10 %). El mínimo de líneas en CI es 85 % | [Informe de CI](https://github.com/GianSandoval5/secureflow-architect/actions/runs/53003123698/artifacts/18345172139) |
| Web con Node 24 | Compilación Angular aprobada y cero vulnerabilidades notificadas por npm audit en esta ejecución | [Registro de compilación](https://github.com/GianSandoval5/secureflow-architect/actions/runs/53003123698/job/164114047860) |
| Navegador | Cuatro usuarios, dos sedes, cierre remoto, segundo factor y diez eventos finales en Piura | [Guion de Playwright](../scripts/browser.py) |

Los tres trabajos finalizaron correctamente. La [integración en Docker Compose](https://github.com/GianSandoval5/secureflow-architect/actions/runs/53003123698/job/164114047424) repitió el recorrido en un entorno limpio de Ubuntu 24.04 y publicó [las capturas de Chromium](https://github.com/GianSandoval5/secureflow-architect/actions/runs/53003123698/artifacts/18346210880).

En la [fase anterior](https://github.com/GianSandoval5/secureflow-architect/actions/runs/52936585072) se aprobaron 16 pruebas con una cobertura de líneas del 95,24 %. Al ampliar el proyecto se mantuvo el mínimo del 85 %.

Los [11 casos del cliente de Keycloak](../src/test/java/pe/secureflow/KeycloakSessionsTests.java) usan un servidor HTTP local controlado para simular respuestas correctas, datos incompletos, rechazo de credenciales, recurso inexistente, fallos del proveedor y demora excesiva. La prueba de navegador utiliza Keycloak real.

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

### 4. Cierre remoto

El guion abrió una segunda sesión de Ana en un contexto independiente de Chromium. Primero canceló la acción y verificó que ambas sesiones seguían visibles. Después confirmó el cierre y comprobó que quedaba una sesión. El perfil cerrado recibió HTTP 401 al consultar la API y el formulario de Keycloak volvió a solicitar sus credenciales. La sesión original pudo seguir operando.

![Dos sesiones de la misma cuenta con identificación de la actual](img/sesiones.png)

### 5. Panel y alerta de Piura

En la sesión conservada se intentó leer otra vez el informe sin permiso. El panel de Carla mostró una alerta para Ana, tres lecturas bloqueadas, una permitida y un cierre remoto. El guion confirmó los diez eventos finales desde el enlace a auditoría. Las pruebas con reloj controlado comprueban que la alerta está activa al segundo 299 y desaparece al segundo 300, y que el contador de 24 horas también expira.

![Métricas de la sede y aviso por lecturas bloqueadas](img/seguridad.png)

<details>
<summary>Ver el panel en pantalla móvil</summary>

<img src="img/seguridad-movil.png" width="390" alt="Panel de seguridad de Piura en vista móvil">

</details>

## Cómo repetir las pruebas

Para repetir todo en un entorno aislado, abre [SecureFlow CI](https://github.com/GianSandoval5/secureflow-architect/actions/workflows/ci.yml) y usa **Run workflow** sobre `main`. Las ejecuciones que cambian solo Markdown o capturas se omiten en los envíos a esa rama. GitHub conserva los reportes y capturas por tiempo limitado.

**Terminal nueva, raíz del proyecto**. Con Maven 3.9, Java 21 y Node 24 puedes validar por separado la API y la web.

```sh
mvn clean verify
(cd frontend && npm ci && npm run build && npm audit --audit-level=high)
```

El resumen de cobertura se encuentra en `target/site/jacoco/index.html`. Los XML de JUnit quedan en `target/surefire-reports`.

**Prueba de navegador en una instancia desechable**. El guion registra un autenticador temporal para Bruno y crea datos persistentes. Nunca lo apuntes a la demo que utilizas habitualmente. Detén primero esa demo con `docker compose down` o con `docker compose -p secureflow-v2 down` si seguiste la actualización en paralelo y verifica que los puertos 8080 y 8180 estén libres. En una terminal nueva, desde la raíz, ejecuta lo siguiente en macOS o Linux.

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
