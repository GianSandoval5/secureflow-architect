# Verificación de SecureFlow

[Inicio](../README.md) · [Arquitectura](arquitectura.md) · [Flujo de integración](../.github/workflows/ci.yml)

## Verificación de la fase 9

**1 de enero de 2027** · [Código 27d7829](https://github.com/GianSandoval5/secureflow-architect/tree/27d78299a9905ddb85a49383aa6c83f40306eca8) · [Ejecución completa](https://github.com/GianSandoval5/secureflow-architect/actions/runs/53139359026) · [Reglas de acceso](arquitectura.md#políticas-de-acceso-contextual)

### Qué cambia con una segunda sesión

El [recorrido en Chromium](../scripts/browser.py) comprueba el ciclo completo con las cuentas de Piura. La cuenta de Diego en Lima permite verificar el aislamiento entre sedes.

1. Bruno aprueba la solicitud de Ana. Al abrir otra sesión de Ana, la lectura devuelve HTTP 403 con `X-Policy-Reason: MULTIPLE_SESSIONS`. La interfaz muestra la restricción y oculta el lote.
2. Ana cancela un primer intento de cierre. Ambas sesiones siguen abiertas. Al confirmar el cierre remoto, el perfil cerrado obtiene un 401 y Keycloak pide autenticarse.
3. Desde la sesión original, Ana abre el lote `SF-2048` con el mismo permiso. Tras la revocación, la siguiente lectura queda bloqueada.
4. Carla ve **Varias sesiones activas** en auditoría, tres lecturas bloqueadas, una permitida y un cierre remoto. La solicitud de Diego en Lima no aparece en Piura.

[Captura de escritorio](img/politica.png) · [Captura móvil](img/politica-movil.png) · [Repetir el caso](../README.md#probar-un-permiso-con-dos-sesiones)

![Auditoría de Piura con el bloqueo por sesiones simultáneas, el cierre remoto y la lectura posterior del mismo permiso](img/auditoria-politica.png)

### Pruebas y cobertura

| Control | Resultado |
| --- | --- |
| [Java](https://github.com/GianSandoval5/secureflow-architect/actions/runs/53139359026/job/164553424691) · [JUnit y JaCoCo](https://github.com/GianSandoval5/secureflow-architect/actions/runs/53139359026/artifacts/18401038288) | 86 pruebas aprobadas, sin omisiones. Se cubrieron 446 de 472 líneas (94,49 %) y 152 de 183 ramas (83,06 %). SpotBugs registró 0 hallazgos |
| [Reglas de acceso](../src/test/java/pe/secureflow/AccessTests.java) | Se verificaron la sede autenticada, la separación Piura/Lima, las reglas ausentes, las sesiones múltiples, la revocación durante una suspensión y los cambios del plazo entre operaciones |
| [Privilegios](../infra/vault/check.sql) | La cuenta de ejecución puede consultar las reglas, sin modificarlas. El rotador no puede leerlas |
| [Frontend](https://github.com/GianSandoval5/secureflow-architect/actions/runs/53139359026/job/164553424771) · [Seguridad](https://github.com/GianSandoval5/secureflow-architect/actions/runs/53139359026/job/164553353582) · [Terraform](https://github.com/GianSandoval5/secureflow-architect/actions/runs/53139359026/job/164553424750) | Compilación, revisión de dependencias, historial, Dockerfile y validación con proveedor simulado. Sin despliegue en Azure |
| [Imagen de la aplicación](https://github.com/GianSandoval5/secureflow-architect/actions/runs/53139359026/artifacts/18402175382) | Trivy analizó 73 paquetes de sistema y 125 de Java sin registrar hallazgos en esa imagen. El inventario CycloneDX contiene 199 componentes |
| [Integración](https://github.com/GianSandoval5/secureflow-architect/actions/runs/53139359026/job/164553424712) · [15 capturas de Chromium](https://github.com/GianSandoval5/secureflow-architect/actions/runs/53139359026/artifacts/18401367281) | Cierre de sesión, lectura y revocación, rotación de credenciales, recuperación de Kafka y Redis, alertas y trazabilidad de la petición en Grafana |

**[Regresión con k6 en GitHub Actions](https://github.com/GianSandoval5/secureflow-architect/actions/runs/53139359026/artifacts/18401867780)**. La versión `27d7829` completó 6.370 solicitudes de auditoría y eventos sin errores HTTP ni respuestas inválidas. Con 12 sesiones se registraron 198,47 solicitudes por segundo y un p95 de eventos de 23,72 ms. Durante la pausa de Redis, las 172 lecturas del panel se atendieron desde PostgreSQL y el p95 de eventos fue de 360,84 ms. Tras solicitar la reanudación, la primera lectura verificada desde Redis llegó en 330 ms.

En una ejecución local independiente con procesos nativos, k6 registró 6.254 solicitudes sin errores HTTP ni resultados inválidos. Durante la pausa de Redis, PostgreSQL atendió las 176 lecturas del panel. La primera lectura comprobada desde Redis tras solicitar la reanudación llegó en 227 ms.

## Verificación de la fase 8

[GitHub Actions](https://github.com/GianSandoval5/secureflow-architect/actions/runs/53071858475) · [Mediciones, gráfica y criterios de aceptación](rendimiento.md)

Se realizaron 6.126 solicitudes de lectura con k6 sin errores HTTP ni respuestas inválidas. La prueba de estrés alcanzó 189,41 solicitudes por segundo con 12 sesiones de la misma cuenta de auditoría. Las pruebas de carga cubren auditoría y eventos. La autorización para leer conciliaciones se verifica por separado con Java y Chromium.

## Verificación de la fase 7

**31 de diciembre de 2026** · [Código ed08b0a](https://github.com/GianSandoval5/secureflow-architect/tree/ed08b0a1e3321c715ecc97d36464c7fe2117b768) · [Ejecución completa](https://github.com/GianSandoval5/secureflow-architect/actions/runs/53070824139) · [Guía de Azure](azure.md)

Se probaron dos entornos distintos. Terraform utilizó AzureRM con datos simulados. La aplicación se ejecutó en contenedores en GitHub Actions con sus servicios de prueba. El trabajo `azure` se omitió porque se trató de un envío de código. No se solicitaron credenciales de Azure ni se creó infraestructura real.

### Infraestructura y publicación

| Prueba | Resultado |
| --- | --- |
| [Terraform 1.12.2 y AzureRM 4.50.0](https://github.com/GianSandoval5/secureflow-architect/actions/runs/53070824139/job/164337811711) | Formato, inicialización sin backend y validación aprobados. Pasaron los cinco [planes simulados](../infra/azure/tests/azure.tftest.hcl) |
| [Política del plan](../scripts/azure/test_guard.py) | Siete pruebas. Se rechazaron cambios de plataforma durante la publicación, reemplazos, imágenes distintas, conexiones inseguras y planes incompletos |
| [Flujo de publicación](../scripts/azure/test_deploy.py) | Cuatro pruebas con sustitutos de Terraform, Docker y Azure CLI. Se comprobó la preparación sin publicar, el despliegue simulado, el rechazo de otra imagen y el bloqueo de ejecuciones sin autorización |

Los planes de Terraform comprueban la plataforma privada sin aplicación, la revisión con digest y las referencias a secretos. También exigen rechazar una etiqueta mutable, una publicación sin servicios y un host con credenciales. Se usaron identificadores ficticios con el formato que exige AzureRM para validar los ámbitos de permisos.

### Aplicación y controles existentes

| Trabajo | Evidencia |
| --- | --- |
| [API](https://github.com/GianSandoval5/secureflow-architect/actions/runs/53070824139/job/164337811702) | 79 pruebas Java aprobadas. La respuesta de `/auth/config` se limita al origen de Keycloak y coincide con la política del navegador. Se rechazaron siete orígenes mal formados o inseguros |
| [JaCoCo y SpotBugs](https://github.com/GianSandoval5/secureflow-architect/actions/runs/53070824139/artifacts/18374360294) | 414 de 440 líneas (94,09 %) y 140 de 171 ramas (81,87 %). Análisis estático sin hallazgos en el umbral configurado |
| [Web](https://github.com/GianSandoval5/secureflow-architect/actions/runs/53070824139/job/164337811761) | Compilación Angular y npm audit aprobados |
| [Seguridad](https://github.com/GianSandoval5/secureflow-architect/actions/runs/53070824139/job/164337713905) | 18 commits sin secretos detectados, 27 verificaciones del Dockerfile y 5 pruebas de política aprobadas |
| [Imagen de la aplicación](https://github.com/GianSandoval5/secureflow-architect/actions/runs/53070824139/artifacts/18373623163) | Trivy identificó 73 paquetes del sistema y 125 de Java sin detectar vulnerabilidades. El inventario CycloneDX contiene 199 componentes |
| [Integración](https://github.com/GianSandoval5/secureflow-architect/actions/runs/53070824139/job/164337811734) · [Capturas](https://github.com/GianSandoval5/secureflow-architect/actions/runs/53070824139/artifacts/18372329550) | Chromium comprobó acceso, TOTP, cierre remoto, revocación y auditoría. Se comprobó la recuperación de Vault, Kafka y Redis, la continuidad de la traza y el panel de Grafana |

En una comprobación local adicional con valores ficticios, Spring Boot cargó el [perfil de Azure](../src/main/resources/application-azure.properties) y resolvió SASL_SSL y JAAS para el productor y el consumidor de Kafka, TLS con verificación del host para Redis, y los orígenes del emisor y de las claves públicas de Keycloak. La prueba comprobó la lectura de configuración sin conectarse a esos servidores.

**Validación pendiente en una suscripción.** Verificar la federación OIDC, permisos reales, extracción de la imagen, montaje de los secretos, DNS privado, conexiones TLS y disponibilidad de la revisión. Estos resultados no certifican una operación en producción.

## Verificación de la fase 6

**31 de diciembre de 2026** · [Código e087892](https://github.com/GianSandoval5/secureflow-architect/tree/e08789297f5eda89b37e508db738c1a09e660abb) · [GitHub Actions](https://github.com/GianSandoval5/secureflow-architect/actions/runs/53069022204) · [Criterios de rechazo](devsecops.md)

### Resultado del análisis de dependencias

Se compararon los JAR de la [fase 5](https://github.com/GianSandoval5/secureflow-architect/tree/bc8b0b3fd1a76a65eadd3f08b06067261ec5b69a) y de esta fase con Trivy 0.77.0 y la misma base de vulnerabilidades, actualizada el 31 de diciembre de 2026 a las 07:08 UTC. Los dos análisis locales se hicieron con `trivy rootfs` sobre un directorio que contenía el JAR de Spring Boot. Se comprobó que ambos informes identificaran el proyecto y sus dependencias.

| Alcance | Paquetes identificados | Críticos | Altos | Medios | Bajos |
| --- | ---: | ---: | ---: | ---: | ---: |
| Dependencias del JAR anterior | 109 | 14 | 14 | 22 | 1 |
| Dependencias del JAR actualizado | 125 | 0 | 0 | 0 | 0 |
| Primera imagen de CI, sistema y Java | 73 + 125 | 0 | 21 | 22 | 13 |
| Imagen final de CI, sistema y Java | 73 + 125 | 0 | 0 | 0 | 0 |

Cada hallazgo corresponde a la combinación de paquete y aviso que informa Trivy. Los 28 hallazgos altos y críticos del JAR anterior corresponden a 27 identificadores distintos. Un mismo aviso puede afectar a varios paquetes. La tabla refleja las versiones y las bases de cada ejecución.

El cambio a Spring Boot 4.2.1 mantuvo Java 21 e incorporó Spring Framework 7, Jackson 3, Tomcat 11 y el cliente Kafka 4.4.0. Se fijaron `lz4-java` en 1.11.4 y `snappy-java` en 1.1.10.9. El broker del laboratorio sigue en 3.9.1.

La [primera ejecución](https://github.com/GianSandoval5/secureflow-architect/actions/runs/53068775319/job/164331194653) rechazó la imagen antes de arrancar los servicios. Los 21 hallazgos altos afectaban a paquetes de Alpine, entre ellos BusyBox, OpenSSL y las bibliotecas de SQLite. El [informe inicial](https://github.com/GianSandoval5/secureflow-architect/actions/runs/53068775319/artifacts/18371794404) conserva el desglose. Se incorporó `apk upgrade --no-cache` al Dockerfile para instalar las actualizaciones de la rama de Alpine de la base fijada. La imagen final incluye BusyBox 1.37.0-r35, OpenSSL 3.5.10-r0 y sqlite-libs 3.54.1-r2. Se mantuvo el criterio de rechazo.

### Evidencias de la ejecución completa

| Control | Resultado | Evidencia |
| --- | --- | --- |
| Historial y configuración | 13 commits sin secretos detectados. Los controles rechazaron las dos muestras temporales. Pasaron 27 comprobaciones del Dockerfile y 5 pruebas de política | [Seguridad](https://github.com/GianSandoval5/secureflow-architect/actions/runs/53069022204/job/164331891966) |
| API y análisis estático | 71 pruebas Java sin fallos ni omisiones. SpotBugs con Find Security Bugs habilitado terminó sin errores ni hallazgos en el umbral configurado | [Java](https://github.com/GianSandoval5/secureflow-architect/actions/runs/53069022204/job/164331966266) |
| JaCoCo local y en CI | 402 de 428 líneas (93,93 %) y 129 de 157 ramas (82,17 %). El mínimo de líneas se mantiene en 85 % | [JUnit, JaCoCo y SpotBugs](https://github.com/GianSandoval5/secureflow-architect/actions/runs/53069022204/artifacts/18371883675) |
| Frontend | Compilación de Angular aprobada y cero vulnerabilidades reportadas por npm audit en esta ejecución | [Web](https://github.com/GianSandoval5/secureflow-architect/actions/runs/53069022204/job/164331966317) |
| Imagen de la aplicación | 199 componentes en CycloneDX 1.7, correspondientes a 198 paquetes y el sistema operativo. Se comprobó que el ID analizado coincidiera con el que arrancó | [Trivy, CycloneDX y resumen](https://github.com/GianSandoval5/secureflow-architect/actions/runs/53069022204/artifacts/18372922386) |
| Contenedor e integración | Usuario sin privilegios, raíz de solo lectura y estado saludable. Chromium comprobó sesiones, TOTP, Vault, Kafka, Redis, alertas y trazas | [Integración](https://github.com/GianSandoval5/secureflow-architect/actions/runs/53069022204/job/164331966247) · [Capturas](https://github.com/GianSandoval5/secureflow-architect/actions/runs/53069022204/artifacts/18372324737) |

### Regresiones que se comprobaron al actualizar

- La API rechaza con 403 un token al que le falte cualquiera de los cinco campos de identidad comprobados. Se validó cada campo por separado.
- La respuesta de Keycloak puede omitir `current` en las demás sesiones. La API determina la sesión actual comparando el identificador de sesión del JWT con la lista activa. Dos inicios de sesión del mismo usuario y el cierre remoto pasaron en navegador.
- Sin colector OTLP, la API sigue generando el contexto de traza local. Con Jaeger en marcha se comprobó que la lectura bloqueada y el reintento de Kafka mantienen la misma traza.

## Verificación de la fase 5

**31 de diciembre de 2026** · [Código b5ffe7b](https://github.com/GianSandoval5/secureflow-architect/tree/b5ffe7bc5fddc6c4511627612dce6e5102e048ef) · [GitHub Actions](https://github.com/GianSandoval5/secureflow-architect/actions/runs/53038084770)

| Prueba | Resultado | Evidencia |
| --- | --- | --- |
| Java 21 | 65 casos aprobados, sin fallos ni omisiones | [JUnit y MockMvc](https://github.com/GianSandoval5/secureflow-architect/actions/runs/53038084770/job/164230532295) |
| JaCoCo local | 400 de 425 líneas (94,12 %) y 128 de 157 ramas (81,53 %). El umbral de líneas sigue en 85 % | [Reportes de CI](https://github.com/GianSandoval5/secureflow-architect/actions/runs/53038084770/artifacts/18360006244) |
| Angular y Node 24 | Compilación aprobada y cero vulnerabilidades notificadas por npm audit en esta ejecución | [Registro web](https://github.com/GianSandoval5/secureflow-architect/actions/runs/53038084770/job/164230532665) |
| Prometheus | Cuatro reglas verificadas antes del umbral, al activarse y al recuperarse | [Casos de promtool](../infra/monitoring/rules.test.yml) |
| Docker Compose y Chromium | Pausas reales, recuperación de dos alertas, reintento correlacionado y 10 paneles de Grafana | [Integración](https://github.com/GianSandoval5/secureflow-architect/actions/runs/53038084770/job/164230532650) · [Capturas de CI](https://github.com/GianSandoval5/secureflow-architect/actions/runs/53038084770/artifacts/18360206327) |

### Qué ocurrió durante las interrupciones

1. Al pausar Vault, la API conservó las conexiones a PostgreSQL. La alerta `SecureFlowVaultUnavailable` se activó y desapareció después de reanudar el servicio y rotar la contraseña.
2. Al pausar Kafka y Redis, Ana recibió un 403. La base conservó el evento y se activó `SecureFlowAuditBacklog`. La prueba esperó a que Prometheus registrara un reintento antes de reanudar los servicios.
3. El consumidor procesó el evento y la alerta se resolvió. Reenviar el primer mensaje incrementó las repeticiones sin cambiar los 11 eventos de Piura. Grafana mostró también el evento de Lima, para un total de 12 procesados y ninguno pendiente.

![Panel local con el historial de las dos alertas y los contadores después de la recuperación](img/grafana.png)

[La prueba de observabilidad](../scripts/monitoring.py) recupera desde Jaeger la traza de la lectura bloqueada mediante la cabecera de respuesta. Verifica el 403, los vínculos entre las operaciones, la presencia de más de un intento durante la pausa y las etiquetas permitidas. Comprueba además que Grafana rechaza el acceso anónimo, ejecuta las consultas de cada panel y verifica las métricas agregadas. El puerto 8080 respondió 401 al intentar consultar las métricas sin iniciar sesión. El puerto de gestión 9091 respondió 200 dentro del entorno de prueba.

### Lectura de la traza en Grafana Explore

En la ejecución local de las capturas, la operación HTTP duró **18,17 ms**. La traza completa duró **13,32 s** porque incluye el trabajo posterior a la respuesta. El primer intento de publicación agotó sus cuatro segundos de espera. El mensaje llegó al consumidor al recuperar Kafka y también llegó el reintento. La captura muestra ambas operaciones de consumo bajo la misma traza.

![Traza del 403 con dos publicaciones y dos entregas en Grafana Explore](img/traza.png)

El panel registró dos repeticiones en esta ejecución. Una provino del reintento y otra del reenvío deliberado del primer evento. Este número puede variar con los tiempos de entrega. El criterio de éxito es que el total permanezca en 12 eventos únicos y que se vacíe la cola. Estos tiempos describen una prueba de interrupción local con datos ficticios, sin carga concurrente de producción.

### Actualización desde la fase 4

En PostgreSQL 16 se cargaron 120 eventos y una solicitud pendiente con el esquema de la fase anterior. Se aplicó la migración dos veces. Los 120 eventos conservaron su contenido con la nueva columna vacía. A continuación se insertó una fila con contexto de traza. Se pudieron leer los 121 eventos después de reiniciar Vault. Esta comprobación adicional se realizó localmente en una base desechable.

## Verificación de la fase 4

**31 de diciembre de 2026** · [Código ad83a10](https://github.com/GianSandoval5/secureflow-architect/tree/ad83a101652b7eb21984797ae12d6eb7a58e4205) · [GitHub Actions](https://github.com/GianSandoval5/secureflow-architect/actions/runs/53035302371)

| Comprobación | Resultado | Evidencia |
| --- | --- | --- |
| Java 21 | 59 pruebas aprobadas, sin fallos ni omisiones. 10 de Vault, 38 de acceso y 11 de sesiones | [JUnit y MockMvc](https://github.com/GianSandoval5/secureflow-architect/actions/runs/53035302371/job/164221361053) |
| JaCoCo local | 329 de 342 líneas (96,20 %) y 109 de 127 ramas (85,83 %). Mínimo exigido de líneas del 85 % | [Reportes de CI](https://github.com/GianSandoval5/secureflow-architect/actions/runs/53035302371/artifacts/18359251623) |
| Web | Angular compilado y cero vulnerabilidades informadas por npm audit en esta ejecución | [Registro web](https://github.com/GianSandoval5/secureflow-architect/actions/runs/53035302371/job/164221360793) |
| Docker Compose y Chromium | Política de Vault, privilegios SQL, interrupción y recuperación, TOTP, permisos por sede, Kafka y Redis | [Registro de integración](https://github.com/GianSandoval5/secureflow-architect/actions/runs/53035302371/job/164221361245) · [Capturas](https://github.com/GianSandoval5/secureflow-architect/actions/runs/53035302371/artifacts/18358738786) |

### Rotación durante una sesión

1. [La prueba de la política](../infra/vault/check.sh) leyó la cuenta permitida. Reutilizar el token, consultar la configuración y solicitar una rotación con la identidad de la API devolvieron **403**. [La comprobación de PostgreSQL](../infra/vault/check.sql) verificó la separación de privilegios.
2. Con Carla en **Seguridad**, se pausó Vault. La última comprobación quedó pendiente y se conservaron los tres bloqueos, una lectura permitida y un cierre remoto de Piura.
3. Al reanudar Vault, el administrador solicitó la rotación. El contador pasó de 0 a 1. En la misma sesión se consultaron los diez eventos y después se registró otro bloqueo mientras Kafka y Redis estaban en pausa. Al recuperarlos, el total llegó a 11 y permaneció en 11 tras reenviar un evento.

![Panel local con verificación pendiente durante la pausa de Vault](img/vault-pausa.png)

[Panel tras la rotación](img/seguridad.png) · [Vista móvil](img/seguridad-movil.png) · [Guion de interrupciones](../scripts/resilience.py)

### Pruebas locales adicionales

En una base desechable con autenticación SCRAM se cargaron 120 eventos y una solicitud pendiente con el esquema de la fase 3. Se ejecutó dos veces la migración de permisos. La cuenta de la API pudo consultar los 120 eventos y la solicitud. Con el periodo de rotación reducido a diez segundos para esta prueba, PostgreSQL rechazó una conexión nueva con la clave anterior y aceptó la nueva. Tras reiniciar Vault volvió a cambiar la clave y se conservaron los 120 eventos. El intervalo predeterminado del laboratorio es de 24 horas.

Las [pruebas de Java](../src/test/java/pe/secureflow/VaultTests.java) usan un servidor HTTP de prueba y H2 para reproducir respuestas incompletas, claves incorrectas, rechazo al arrancar y conexiones ocupadas durante un cambio. [Las de autorización](../src/test/java/pe/secureflow/AccessTests.java) verifican que la ruta de estado devuelve 401 sin sesión y 403 para el analista y el supervisor. El auditor recibe únicamente `healthy`, `lastCheck` y `rotations`.

## Verificación de la fase 3

**31 de diciembre de 2026** · [Código acd89fc](https://github.com/GianSandoval5/secureflow-architect/tree/acd89fc421b758c43a445cd7f1c8b52c7cd99d0e) · [GitHub Actions](https://github.com/GianSandoval5/secureflow-architect/actions/runs/53007697325)

| Prueba | Resultado | Evidencia |
| --- | --- | --- |
| Java 21 | 48 pruebas aprobadas, cero fallos y cero omitidas | [JUnit y MockMvc](https://github.com/GianSandoval5/secureflow-architect/actions/runs/53007697325/job/164129432167) |
| JaCoCo local | 270 de 280 líneas (96,43 %) y 91 de 107 ramas (85,05 %). El mínimo de líneas en CI es 85 % | [Reportes XML y HTML](https://github.com/GianSandoval5/secureflow-architect/actions/runs/53007697325/artifacts/18347746907) |
| Web con Node 24 | Compilación Angular aprobada y cero vulnerabilidades notificadas por npm audit en esta ejecución | [Registro de compilación](https://github.com/GianSandoval5/secureflow-architect/actions/runs/53007697325/job/164129432129) |
| Chromium | Sesiones, TOTP, separación por sede, auditoría y recuperación ante interrupciones | [Integración con Docker Compose](https://github.com/GianSandoval5/secureflow-architect/actions/runs/53007697325/job/164129431724) |

La [fase 2](https://github.com/GianSandoval5/secureflow-architect/actions/runs/53003123698) tenía 34 pruebas y 96,70 % de cobertura local de líneas. La fase 3 añadió 14 casos. Entre ellos hay entregas simultáneas del mismo evento, recuperación tras un error de escritura, aislamiento de caché por sede, versiones y respuestas de Redis dañadas o no disponibles.

La ejecución de CI publicó [las capturas de Chromium](https://github.com/GianSandoval5/secureflow-architect/actions/runs/53007697325/artifacts/18347209288). Los [guiones de integración](../scripts/resilience.py) separan la lectura del panel de las pruebas que interrumpen servicios.

## Prueba de interrupción y recuperación

En local se utilizaron procesos independientes de Kafka 3.9.1, Redis 7.4.7, PostgreSQL 16, Keycloak 26.8.4, Java y Chromium. Las pruebas de GitHub Actions usan contenedores y una base desechable. Los datos son sintéticos.

| Paso en Piura | Registrados | Procesados | Pendientes | Desglose |
| --- | ---: | ---: | ---: | --- |
| Panel al día | 10 | 10 | 0 | Redis |
| Kafka y Redis pausados, nueva lectura sin permiso | 11 | 10 | 1 | PostgreSQL |
| Servicios reanudados | 11 | 11 | 0 | Redis |
| Reenvío del primer mensaje | 11 | 11 | 0 | Redis |

La solicitud de Diego quedó en Lima. Los números de la tabla corresponden exclusivamente a Piura. La última fila prueba el efecto de la entrega duplicada sobre los contadores.

![Panel con diez eventos procesados antes de la interrupción](img/eventos.png)

Al detener temporalmente los dos servicios, Ana siguió sin poder consultar el informe. Se guardó el intento y se conservó el último desglose procesado.

![El panel de contingencia muestra un evento pendiente y PostgreSQL como fuente](img/contingencia.png)

Tras la recuperación se reenvió el ID 1 con la clave de Piura. La captura local muestra una entrega repetida descartada. La suma de los tipos siguió en 11.

![El panel muestra once eventos procesados y una repetición descartada](img/recuperacion.png)

<details>
<summary>Ver el flujo de eventos en el móvil</summary>

<img src="img/eventos-movil.png" width="390" alt="Distribución de eventos de Piura en Chromium móvil">

</details>

### Actualización de la fase 2

En una comprobación local adicional se inicializó PostgreSQL con el esquema de la fase 2, una solicitud pendiente y 120 eventos sintéticos. La aplicación arrancó antes que Kafka y Redis. Al iniciar Kafka se procesaron 80 eventos de Piura y 40 de Lima. Al reiniciar la aplicación se mantuvieron los 120 registros procesados y la solicitud pendiente. Esta comprobación de migración es independiente del recorrido de Chromium.

## Pruebas de identidad y autorización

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

Para repetir todo en un entorno aislado, abre [SecureFlow CI](https://github.com/GianSandoval5/secureflow-architect/actions/workflows/ci.yml) y usa **Run workflow** sobre `main`. Los envíos a `main` que solo cambian Markdown o capturas PNG en `docs/img/` ejecutan los controles de historial y configuración. La ejecución manual y las solicitudes de cambio incluyen todos los trabajos. GitHub conserva los reportes y capturas por tiempo limitado.

**Terminal nueva, raíz del proyecto**. Con Maven 3.9, Java 21 y Node 24 puedes validar por separado la API y la web.

```sh
mvn clean verify
(cd frontend && npm ci && npm run build && npm audit --audit-level=high)
```

El resumen de cobertura se encuentra en `target/site/jacoco/index.html`. Los XML de JUnit quedan en `target/surefire-reports` y el análisis de bytecode en `target/spotbugsXml.xml`. Para ejecutar los controles de historial, imagen y permisos, consulta [DevSecOps](devsecops.md).

**Prueba de navegador en una instancia desechable**. El guion registra un autenticador temporal para Bruno y crea datos persistentes. Nunca lo apuntes a la demo que utilizas habitualmente. Detén primero esa demo con `docker compose down` o con `docker compose -p secureflow-v2 down` si seguiste la actualización en paralelo y verifica que los puertos 8080, 8180 y 3000 estén libres. En una terminal nueva, desde la raíz, ejecuta lo siguiente en macOS o Linux.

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
docker compose -p "$proyecto" exec -T prometheus promtool check config /etc/prometheus/prometheus.yml
docker compose -p "$proyecto" exec -T prometheus promtool test rules /etc/prometheus/rules.test.yml
docker compose -p "$proyecto" exec -T -e SF_DISPOSABLE=1 vault sh /bootstrap/check.sh
docker compose -p "$proyecto" exec -T postgres psql -U secureflow -X -v ON_ERROR_STOP=1 < infra/vault/check.sql
SF_DISPOSABLE=1 python scripts/browser.py
```

El recorrido local normal comprueba la política de Vault, los permisos de PostgreSQL y la verificación de la credencial en el panel. También comprueba que la auditoría llegue a diez eventos procesados y que Redis sirva el desglose. Las pausas, el reenvío automático y las verificaciones de trazas y Grafana se ejecutan en el trabajo de integración de GitHub Actions, dentro del proyecto desechable `secureflow-ci`.

Las capturas aparecen en `test-results/`. Para eliminar solo los volúmenes de la prueba, en esa misma terminal comprueba que `echo "$proyecto"` muestre el nombre temporal y ejecuta `docker compose -p "$proyecto" down -v`. Las credenciales y las semillas TOTP no forman parte de las evidencias.
