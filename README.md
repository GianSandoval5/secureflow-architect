# SecureFlow Architect

[![SecureFlow CI](https://github.com/GianSandoval5/secureflow-architect/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/GianSandoval5/secureflow-architect/actions/workflows/ci.yml)

**Acceso temporal a un informe de conciliaciones bancarias.** Un analista justifica la lectura, un supervisor de su sede decide y un auditor puede reconstruir lo ocurrido. El permiso dura 15, 30 o 60 minutos. Al revocarlo, la siguiente consulta queda bloqueada incluso con la sesión del analista abierta.

[Arquitectura y reglas](docs/arquitectura.md) · [Pruebas y cobertura](docs/pruebas.md) · [Sesiones](docs/img/sesiones.png) · [Auditoría](docs/img/auditoria-politica.png) · [Vista móvil](docs/img/politica-movil.png)

## Fase 9 · Zero Trust y acceso contextual

**¿Qué pasa si Ana abre otra sesión después de que Bruno aprueba su permiso?** La API bloquea la lectura y registra el motivo. Desde **Políticas**, Ana puede identificar la restricción y cerrar la otra sesión. Si el permiso sigue vigente y cumple las reglas de la sede, podrá leer el informe sin solicitar una nueva aprobación.

Al solicitar, aprobar o leer, la API comprueba las sesiones de la persona que ejecuta la acción, el estado de su sede y el plazo autorizado. Las restricciones permiten seguir rechazando solicitudes y revocando permisos.

**[GitHub Actions](https://github.com/GianSandoval5/secureflow-architect/actions/runs/53139359026)** · 86 pruebas Java aprobadas · 94,49 % de cobertura de líneas Java · 6.370 solicitudes de auditoría y eventos sin errores en la nueva ejecución de k6

![Panel de Políticas de Ana con dos sesiones y acceso restringido](docs/img/politica.png)

[Ver el bloqueo en auditoría](docs/img/auditoria-politica.png) · [Reglas y límites](docs/arquitectura.md#políticas-de-acceso-contextual) · [Demostración](#probar-un-permiso-con-dos-sesiones) · [Pruebas de la fase 9](docs/pruebas.md#verificación-de-la-fase-9)

## Fase 8 · Rendimiento y recuperación con k6

**6.126 solicitudes HTTP sin errores ni respuestas inválidas** en las rutas de auditoría y eventos. Con Redis en pausa, PostgreSQL atendió las 172 lecturas del panel. El p95 de eventos pasó de 31,35 ms a 365,27 ms durante la interrupción. Tras reanudar Redis, la primera lectura verificada desde la caché llegó en 332 ms.

![Comparación de la latencia de auditoría y eventos en las cuatro fases de k6](docs/img/rendimiento.png)

[Resultados y cómo repetir la prueba](docs/rendimiento.md) · [Ejecución en GitHub Actions](https://github.com/GianSandoval5/secureflow-architect/actions/runs/53071858475/job/164341021676)

## Fase 7 · Azure y Terraform

El flujo de publicación reutiliza en Azure Container Apps la imagen probada en Docker Compose. Angular obtiene el origen de Keycloak desde la API. La política del navegador y la validación del emisor usan ese mismo origen.

La primera operación prepara el entorno privado, DNS, Azure Container Registry, Key Vault y la identidad administrada. La segunda publica la imagen que pasó las pruebas y fija su digest. GitHub Actions usa OIDC y rechaza cambios destructivos en el plan.

**Validación sin recursos en Azure.** El despliegue queda desactivado por defecto. La base de datos, Keycloak, Vault, Kafka y Redis deben estar disponibles antes de publicar la aplicación.

**[GitHub Actions](https://github.com/GianSandoval5/secureflow-architect/actions/runs/53070824139)** · 79 pruebas Java aprobadas · 94,09 % de cobertura de líneas Java · 5 escenarios de Terraform y 11 pruebas de publicación aprobados

[Guía y arquitectura de Azure](docs/azure.md) · [Pruebas de la fase 7](docs/pruebas.md#verificación-de-la-fase-7) · [Terraform](infra/azure)

## Fase 6 · DevSecOps

Trivy revisó **73 paquetes de Alpine y 125 de Java** en la imagen final. La [primera ejecución](https://github.com/GianSandoval5/secureflow-architect/actions/runs/53068775319) había detenido la integración por 21 hallazgos de severidad alta en Alpine. Actualizamos los paquetes afectados y repetimos el análisis con el mismo umbral de rechazo.

El pipeline examina el historial de Git, prueba los detectores con muestras temporales y analiza el código Java. Antes de iniciar la demo, revisa la imagen y genera un inventario CycloneDX de sus componentes. Luego comprueba que el contenedor ejecuta la imagen analizada como usuario sin privilegios y con el sistema de archivos raíz en modo de solo lectura.

**[GitHub Actions](https://github.com/GianSandoval5/secureflow-architect/actions/runs/53069022204)** · 71 pruebas Java aprobadas · 93,93 % de cobertura de líneas Java · 5 pruebas de política aprobadas · 0 vulnerabilidades detectadas en la imagen final por Trivy

[Controles y límites](docs/devsecops.md) · [Resultados antes y después](docs/pruebas.md#verificación-de-la-fase-6)

## Fase 5 · Observabilidad de la API y de Kafka

Cuando la API bloquea una lectura, responde con **403** y guarda el intento en PostgreSQL. Si Kafka está detenido, el panel de eventos lo muestra como pendiente. ¿Cómo distinguir una denegación correcta de un fallo de entrega? En Grafana puedes comparar las respuestas HTTP con los eventos pendientes y revisar la alerta. En Jaeger puedes seguir la misma lectura desde la API hasta el consumidor, incluidos los reintentos.

![Panel de Grafana con el tráfico HTTP, las alertas y los eventos de ambas sedes](docs/img/grafana.png)

**[GitHub Actions](https://github.com/GianSandoval5/secureflow-architect/actions/runs/53038084770)** · 65 pruebas Java aprobadas · 94,12 % de cobertura local de líneas Java · 4 reglas verificadas con promtool

En la [traza de la prueba](docs/img/traza.png), la API respondió en **18,17 ms**. La auditoría terminó **13,32 s** después del inicio de la solicitud, tras recuperar Kafka. El panel registró dos entregas repetidas y mantuvo el total en 12 eventos únicos.

[Probar el panel](#seguir-una-solicitud-en-grafana) · [Arquitectura y alertas](docs/arquitectura.md#observabilidad) · [Evidencias](docs/pruebas.md#verificación-de-la-fase-5)

## Fase 4 · Rotación de credenciales con Vault

¿Qué ocurre si cambia la contraseña de PostgreSQL en plena sesión? La API obtiene la nueva clave con AppRole, comprueba que puede conectarse y renueva las conexiones sin interrumpir las que están en uso. En **Seguridad**, Carla puede comprobar cuándo se verificó la credencial por última vez y cuántos cambios aplicó la API desde su arranque.

![Panel del auditor después de aplicar una rotación mientras la API seguía en ejecución](docs/img/seguridad.png)

En la [prueba de rotación](docs/pruebas.md#verificación-de-la-fase-4) pausamos Vault. El panel siguió consultando los datos de Piura y avisó del problema. Al reanudar Vault y cambiar la clave, el contador pasó de 0 a 1. La cuenta de la aplicación carece de permisos para iniciar ese cambio o leer la configuración de Vault.

**[GitHub Actions](https://github.com/GianSandoval5/secureflow-architect/actions/runs/53035302371)** · 59 pruebas Java aprobadas · 96,20 % de cobertura local de líneas Java · Rotación en vivo verificada con Chromium

[Probar la rotación](#probar-la-rotación-en-vivo) · [Cuentas y permisos](docs/arquitectura.md#credenciales-de-postgresql) · [Panel durante la pausa](docs/img/vault-pausa.png)

## Fase 3 · Auditoría con Kafka y Redis

Cuando el acceso a un informe se deniega, el intento se guarda en PostgreSQL. Kafka distribuye el evento para que un consumidor actualice los contadores de la sede. Redis conserva el desglose por tipo durante un máximo de 60 segundos. El auditor puede ver cuánto se procesó y cuánto falta en **Eventos**.

![Flujo de eventos de Piura con 11 procesados y un duplicado descartado](docs/img/recuperacion.png)

En la [prueba de interrupción y recuperación](docs/pruebas.md#prueba-de-interrupción-y-recuperación), Kafka y Redis dejaron de responder al mismo tiempo. La API bloqueó una lectura sin permiso, PostgreSQL conservó el intento y el panel mostró un evento pendiente. Tras reanudar los servicios, el total llegó a 11. Una segunda entrega del mismo evento mantuvo el total en 11.

**[Verificación en GitHub Actions](https://github.com/GianSandoval5/secureflow-architect/actions/runs/53007697325)** · 48 pruebas Java · 96,43 % de cobertura local de líneas Java · Flujos de identidad y recuperación en Chromium

## Fase 2 · Sesiones y alertas

Cada usuario puede revisar sus sesiones activas y cerrar otra desde **Mis sesiones**. El auditor tiene un panel por sede con las lecturas permitidas, los bloqueos y los cierres remotos de las últimas 24 horas. Una alerta señala tres o más lecturas bloqueadas de la misma cuenta en cinco minutos.

![Panel de seguridad de Piura con tres bloqueos, una lectura permitida y un cierre remoto](docs/img/seguridad.png)

## Probar el caso en tu computadora

Necesitas Git, Python 3 y Docker con Compose v2. Deja libres los puertos 8080, 8180 y 3000. La aplicación y las cuentas de ejemplo están pensadas para un laboratorio local con datos ficticios.

### Actualizar desde las fases 2 a 8

**Terminal nueva, en la raíz de tu clon**. Usa el nombre del proyecto de Compose que ya tiene tus datos. Si iniciaste el entorno con `-p secureflow-v2`, conserva ese parámetro en los dos comandos de Compose.

```sh
git pull --ff-only
python3 scripts/setup.py
docker compose up -d --build
docker compose ps
```

El script conserva `.env` y genera los archivos privados de `.secrets/` que falten, incluida la clave de Grafana. El servicio `schema` crea las políticas iniciales que falten, conserva los límites de las sedes ya configuradas, aplica los permisos y finaliza con código 0. Vault registra la cuenta de PostgreSQL y la API procesa también la auditoría anterior. Los eventos antiguos pueden aparecer como pendientes durante la primera carga. No se requiere reiniciar la configuración de Keycloak. Continúa con el [inicio de sesión](#iniciar-sesión).

### Si aún tienes la fase 1

El dominio anterior de Keycloak no tiene los permisos de cuenta de esta versión. La importación de inicio conserva los dominios existentes. Para probar la actualización sin borrar los datos anteriores, usa otro proyecto de Compose. Esto crea cuentas y una base de datos independientes.

**Terminal nueva, en la raíz del repositorio que ya tienes**

```sh
git pull --ff-only
docker compose down
python3 scripts/setup.py
docker compose -p secureflow-v2 up -d --build
docker compose -p secureflow-v2 ps
```

Usa también `-p secureflow-v2` en los comandos posteriores de Compose. Bruno deberá vincular su código temporal en esta instancia nueva. Si prefieres conservar la misma instancia, consulta [los cambios del dominio](docs/arquitectura.md#actualizar-el-dominio-existente). Continúa con el [inicio de sesión](#iniciar-sesión).

### Instalación nueva

**Terminal nueva, desde tu carpeta de proyectos**

```sh
git clone https://github.com/GianSandoval5/secureflow-architect.git
cd secureflow-architect
python3 scripts/setup.py
docker compose up -d --build
docker compose ps
```

### Iniciar sesión

Espera a que respondan [la API](http://localhost:8080/actuator/health) y [el dominio de Keycloak](http://localhost:8180/realms/secureflow). Abre **[SecureFlow en localhost](http://localhost:8080/)** y selecciona **Ingresar con Keycloak**. Utiliza `localhost` tal como aparece en el enlace para que coincida con la dirección de retorno registrada.

El script crea `.env` para las cuentas iniciales y `.secrets/` para Vault y Grafana. Conserva ambos en privado. Si `.env` ya existe, el script lo conserva. Ábrelo para consultar las contraseñas de los usuarios de demostración. Los nombres de la primera columna son los usuarios de inicio de sesión.

| Usuario | Rol y sede | Clave en .env | Qué puede hacer |
| --- | --- | --- | --- |
| `ana` | Analista · Piura | `SF_ANA_PASSWORD` | Solicitar acceso y consultar el informe con autorización |
| `bruno` | Supervisor · Piura | `SF_BRUNO_PASSWORD` | Aprobar, rechazar o revocar solicitudes de Piura |
| `carla` | Auditora · Piura | `SF_CARLA_PASSWORD` | Leer las solicitudes y los eventos de Piura |
| `diego` | Analista · Lima | `SF_DIEGO_PASSWORD` | Probar la separación entre sedes |

### Demostración en cinco pasos

1. Entra como **ana** e intenta abrir el informe. Verás un acceso denegado. Solicita 15 minutos con el motivo «Validar diferencias del cierre de caja».
2. Abre otro perfil del navegador para **bruno**. En el primer ingreso, vincula una aplicación de códigos temporales con el QR que presenta Keycloak. Conserva esa entrada para los siguientes inicios de sesión. Aprueba la solicitud de Ana.
3. Vuelve al perfil de **ana**, pulsa **Actualizar** y abre el informe. El lote ficticio `SF-2048` muestra 142 coincidencias y 3 diferencias.
4. En el perfil de **bruno**, pulsa **Revocar**. Sin cerrar la sesión de Ana, intenta abrir de nuevo el informe. El servidor deniega la lectura.
5. Ingresa como **carla** y revisa los eventos en orden cronológico inverso. Como prueba adicional, crea una solicitud con **diego**. Bruno y Carla no pueden verla. Lima no tiene supervisor en esta versión.

Para cambiar de cuenta en un solo perfil usa **Cerrar sesión**. Las pestañas del mismo perfil comparten la sesión de Keycloak.

### Probar un permiso con dos sesiones

Haz esta variante justo después del paso 2 de la demostración, con la solicitud aprobada.

1. Abre otra sesión de **ana** en un perfil independiente. En el primero, pulsa **Actualizar** y luego **Abrir informe**. La solicitud figura como aprobada, pero la API responde con HTTP 403.
2. En **Políticas**, comprueba que aparecen dos sesiones. Pulsa **Revisar sesiones**, **Cerrar otra sesión** y **Confirmar cierre**. El segundo perfil tendrá que volver a identificarse.
3. Regresa a **Solicitudes** en el primer perfil y abre el informe. Continúa con la revocación del paso 4. En la auditoría de **carla**, busca la razón **Varias sesiones activas** en la lectura anterior al cierre remoto.

### Probar el cierre remoto y una alerta

1. Abre **ana** en dos perfiles independientes del navegador. En **Mis sesiones**, identifica el perfil marcado como actual. Cierra el otro y confirma la acción.
2. En el segundo perfil, pulsa **Actualizar**. La aplicación pide iniciar sesión nuevamente. El primer perfil sigue funcionando.
3. Con Ana sin permiso vigente, intenta abrir el informe hasta acumular tres bloqueos en cinco minutos.
4. Con **carla**, abre **Seguridad** y entra en **Ver auditoría**. Verás las lecturas denegadas y el cierre remoto. El panel se actualiza cada 20 segundos mientras la pestaña permanece visible.

![Gestión de dos sesiones de la misma cuenta](docs/img/sesiones.png)

### Comprobar los contadores

Entra como **carla** y abre **Eventos**. Compara **Registrados** con **Procesados**. La diferencia es la cantidad pendiente. Pulsa **Actualizar** una segunda vez para revisar la caché. La etiqueta indica si el desglose se leyó de Redis o PostgreSQL. El panel **Seguridad** sigue calculando los bloqueos y las alertas directamente en PostgreSQL.

### Probar la rotación en vivo

1. Entra como **carla** y abre **Seguridad**. Anota el número de rotaciones aplicadas.
2. En una **terminal nueva, desde la raíz del proyecto**, ejecuta el comando administrativo del laboratorio. Conserva la opción `-p` si elegiste otro nombre de proyecto.

   ```sh
   docker compose exec -T vault sh /bootstrap/rotate.sh
   ```

3. Espera unos segundos y pulsa **Actualizar**. El contador debe aumentar en uno. Abre **Auditoría** para comprobar que puedes leer los eventos en la misma sesión.

Vault también tiene programada una rotación cada 24 horas. La API revisa la credencial cada cinco segundos. El contador mide los cambios aplicados por esa instancia y vuelve a cero al reiniciar la API.

### Seguir una solicitud en Grafana

1. Abre [Grafana](http://localhost:3000/d/sf-ops/secureflow). Usa `admin` y la contraseña que figura a la derecha de `GF_SECURITY_ADMIN_PASSWORD=` en el archivo privado `.secrets/grafana.env`. La cuenta de operación es independiente de Keycloak.
2. En otra ventana, inicia sesión como **ana** sin permiso vigente. Abre las herramientas de desarrollador del navegador, entra en **Red** y pulsa **Abrir informe**.
3. Selecciona la respuesta **403** de `/api/reconciliation`. Copia únicamente el valor de la cabecera de respuesta `X-Trace-Id`. En Grafana, abre **Explore**, selecciona **Jaeger** y selecciona **TraceID**. Pega el identificador y pulsa **Run query**. La exportación puede tardar unos segundos.
4. Localiza `api.request`, `audit.publish` y `audit.project`. Vuelve al panel **SecureFlow · Operaciones** para comparar la latencia, los códigos HTTP y los eventos procesados de todas las sedes.

Para observar las alertas sin interrumpir tu instalación, consulta la [prueba de fallos controlados](docs/pruebas.md#verificación-de-la-fase-5). Las alertas se muestran en Grafana y no envían mensajes externos.

## Componentes

| Componente | Implementación |
| --- | --- |
| Interfaz | Angular 22, TypeScript y Keycloak JS. La aplicación compilada se sirve desde Spring Boot |
| Identidad | Keycloak 26.8.4, OpenID Connect, código de autorización con PKCE y segundo factor TOTP para Bruno |
| Autorización | Java 21, Spring Boot 4.2.1 y Spring Security. Rol, sede, titular, estado y vigencia del permiso |
| Secretos | HashiCorp Vault 2.2.3, AppRole, motor de bases de datos y renovación de conexiones con HikariCP |
| Datos | PostgreSQL 16, Spring JDBC y transacciones para las decisiones y sus eventos |
| Eventos | Apache Kafka 3.9.1 en modo KRaft, Spring Kafka, reintentos e idempotencia en PostgreSQL |
| Caché | Redis 7.4, claves por sede y versión, consulta alternativa en PostgreSQL |
| Observabilidad | Micrometer, Prometheus 3.13.7, OpenTelemetry, Jaeger 2.23.0 y Grafana 12.4.18 |
| Seguridad de la compilación | Gitleaks, SpotBugs, Find Security Bugs, npm audit, Trivy y CycloneDX |
| Infraestructura | Terraform, Azure Container Apps, ACR, Azure Key Vault, identidad administrada y DNS privado |
| Calidad | JUnit, MockMvc, JaCoCo, Playwright, Docker Compose y GitHub Actions |

### Detener y volver a iniciar

**Misma terminal, desde la raíz del repositorio**

```sh
docker compose down
docker compose up -d --no-build
```

Los volúmenes conservan las cuentas, el segundo factor, los permisos y el historial. Usa `docker compose up -d --build` después de actualizar el código. Keycloak importa el dominio al crearlo. Cambiar las variables de entorno después del primer inicio no actualiza las contraseñas almacenadas.

## Alcance de la demo

La demo permite probar autenticación, autorización temporal, auditoría y rotación de la cuenta de PostgreSQL de la API. Keycloak usa almacenamiento local. Vault se ejecuta en modo de desarrollo, en memoria y por HTTP, sin publicar el puerto 8200 al anfitrión. En cada arranque de Vault se genera una nueva identidad AppRole y se cambia la clave de la aplicación. El informe contiene datos sintéticos. No expongas esta instalación a Internet ni uses credenciales reales.

La alerta es una regla temporal sobre lecturas del informe. No analiza contraseñas fallidas, ubicaciones ni fraude. El laboratorio utiliza un único broker y una instancia de Redis sin exponer puertos al equipo anfitrión. Las instrucciones de Docker Compose son para uso local. Consulta los [requisitos de Azure](docs/azure.md) antes de habilitar una publicación.

**Gian Sandoval** · Software Architect

[GitHub](https://github.com/GianSandoval5) · [LinkedIn](https://www.linkedin.com/in/giansandoval/) · [Web](https://giansandoval.com)
