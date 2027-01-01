# Arquitectura de SecureFlow

[Inicio](../README.md) · [Pruebas](pruebas.md) · [Políticas en Java](../src/main/java/pe/secureflow/AccessPolicy.java) · [Dominio de Keycloak](../infra/keycloak/secureflow-realm.json)

## Identidad y autorización

El diagrama muestra la demo local. La aplicación obtiene el origen público de Keycloak mediante `GET /auth/config`. En el [perfil de Azure](azure.md), el valor procede de `KEYCLOAK_PUBLIC` y usa HTTPS. El [controlador](../src/main/java/pe/secureflow/IdentityConfig.java) valida el origen antes de utilizarlo en la política de seguridad del navegador. Los secretos de conexión permanecen fuera de la respuesta.

```mermaid
flowchart TD
    UI["Navegador con Angular"] -->|"Ingreso y segundo factor"| KC["Keycloak · localhost:8180"]
    KC -->|"Código de autorización"| UI
    UI -->|"Código y verificador PKCE"| KC
    UI -->|"Bearer JWT"| API["Spring Boot · localhost:8080"]
    API -->|"Claves públicas"| KC
    API -->|"Verificar la sesión activa"| KC
    API --> P{"Rol y sede válidos"}
    P -->|"No"| D["Acceso denegado"]
    P -->|"Sí"| S["Reglas de la operación"]
    S -->|"Permiso y auditoría"| DB[("PostgreSQL")]
```

El proveedor de identidad recibe la contraseña y el segundo factor. El cliente web público intercambia el código mediante PKCE con S256. Keycloak JS conserva los tokens en memoria. La API verifica la firma mediante las claves del dominio, el emisor y la audiencia `secureflow-api`. También exige vencimiento, sujeto, usuario, cliente autorizado `secureflow-web` y un único rol y sede reconocidos. Consulta [Actor.java](../src/main/java/pe/secureflow/Actor.java) y [la configuración del servidor](../src/main/resources/application.properties).

La cuenta de Bruno tiene la acción inicial `CONFIGURE_TOTP`. La prueba cierra su sesión y comprueba un nuevo inicio con código temporal. Esta configuración cubre la cuenta de ejemplo. La API no exige una prueba de autenticación reforzada en cada decisión. Antes de añadir supervisores se debe exigir el segundo factor por política de rol y validar el nivel de autenticación requerido.

## Políticas de acceso contextual

La fase 9 aplica principios de Zero Trust a tres acciones concretas. [SessionGuard](../src/main/java/pe/secureflow/SessionGuard.java) contrasta el identificador de sesión del token con Keycloak y cuenta las sesiones de esa cuenta. [AccessPolicy](../src/main/java/pe/secureflow/AccessPolicy.java) consulta en PostgreSQL la regla de la sede del token validado. [AccessController](../src/main/java/pe/secureflow/AccessController.java) combina ese contexto con la autorización de cada operación.

| Acción | Cuenta evaluada | Requisitos adicionales | Evento si falla la política |
| --- | --- | --- | --- |
| Solicitar | Analista | Motivo y plazo válidos | `REQUEST_BLOCKED` |
| Aprobar | Supervisor | Solicitud pendiente de otra persona de su sede | `APPROVAL_BLOCKED` |
| Leer | Analista | Permiso propio, aprobado y vigente en su sede | `BLOCKED` |

El panel obtiene `site`, `activeSessions`, `maxMinutes` y `restriction` de `GET /api/security/policy`. La respuesta describe el contexto en ese instante. La API vuelve a comprobar las condiciones al ejecutar la operación, aunque el cliente omita el panel o conserve una captura anterior.

| Motivo | Condición que bloquea el acceso |
| --- | --- |
| `NO_POLICY` | Falta la regla de la sede. El panel devuelve un máximo de 0 minutos |
| `SITE_SUSPENDED` | La sede está suspendida |
| `MULTIPLE_SESSIONS` | La sesión actual es válida y la cuenta tiene más de una sesión abierta |
| `DURATION_LIMIT` | La duración original supera el máximo vigente. Se comprueba en la operación, incluso si quedan pocos minutos |

El primer motivo aplicable produce HTTP 403, con `reason` en el cuerpo y `X-Policy-Reason` en la cabecera. La transacción registra el motivo en `audit_event.policy_reason` antes de salir, sin conceder acceso ni cambiar el permiso. Una lectura sin permiso vigente genera un bloqueo genérico. Si Keycloak ya cerró la sesión actual, la petición falla antes con HTTP 401.

**Restricción temporal y revocación.** Al cerrar la sesión adicional, un permiso aún vigente puede volver a utilizarse. Su vencimiento original se mantiene. Para invalidarlo de forma definitiva, un supervisor debe revocarlo. El cierre remoto, el rechazo, la revocación y la auditoría siguen disponibles para los perfiles autorizados.

### Administrar las reglas del laboratorio

El [esquema](../src/main/resources/schema.sql) inicializa Piura y Lima con un máximo de 60 minutos y conserva los valores existentes al volver a ejecutarse. El administrador de la base puede ajustar `max_minutes` a 15, 30 o 60 y usar `suspended` para suspender una sede. Una fila eliminada se vuelve a crear en la próxima migración. La [cuenta de la API](../infra/vault/roles.sql) solo tiene permiso de lectura sobre `site_policy` y el rotador carece de acceso a esa tabla.

**Terminal nueva, en la raíz del repositorio**, con Docker Compose en ejecución. Esta consulta permite verificar las reglas sin cambiarlas.

```sh
docker compose exec -T postgres psql -X -U secureflow -d secureflow -v ON_ERROR_STOP=1 \
  -c 'SELECT site, suspended, max_minutes FROM site_policy ORDER BY site'
```

**Alcance.** La comprobación ocurre por operación. El rol y la sede proceden del JWT y pueden conservar su valor hasta que se renueve. La verificación de sesiones y la lectura en PostgreSQL no son atómicas entre servicios. Un cambio posterior no retira información ya entregada. El laboratorio no verifica la integridad del dispositivo ni la ubicación física.

## Ciclo de un permiso

```mermaid
stateDiagram-v2
  [*] --> Pendiente
  Pendiente --> Rechazado: Rechazar
  Pendiente --> Vigente: Aprobar
  Vigente --> Revocado: Revocar
  Vigente --> Vencido: Alcanzar el plazo
  Rechazado --> [*]
  Revocado --> [*]
  Vencido --> [*]
```

- **Separación de funciones.** La API toma el titular y la sede de la identidad autenticada. El supervisor debe pertenecer a la misma sede y ser distinto del titular.
- **Concurrencia.** La restricción única sobre `open_owner` admite una solicitud abierta por titular. Una decisión bloquea la fila en PostgreSQL y vuelve a comprobar su estado. Ante dos decisiones simultáneas, una se confirma y la otra recibe 409.
- **Vencimiento.** El reloj del servidor fija el plazo desde la aprobación. El estado vencido se calcula al consultar. La siguiente solicitud libera el espacio del permiso expirado. No se crea un evento de vencimiento automático.
- **Revocación.** En cada lectura se comprueba el permiso en la base. Revocar bloquea la siguiente lectura. El contenido ya entregado puede permanecer visible hasta 15 segundos en la pantalla. Revocar el permiso no cierra la sesión de Keycloak.
- **Auditoría.** La creación y las decisiones guardan su evento en la misma transacción. También se registran las lecturas concedidas o bloqueadas al analista. No se registran aquí todos los errores HTTP ni todos los eventos de Keycloak. El historial se filtra por sede y la interfaz presenta las últimas 100 filas.

## Sesiones de Keycloak

Tras validar el JWT, [SessionGuard](../src/main/java/pe/secureflow/SessionGuard.java) consulta las sesiones de la propia cuenta y compara el campo `sid` del token con el identificador que devuelve Keycloak. La comprobación se hace antes de cada operación de `/api/**`. Una sesión que desaparece del proveedor recibe 401 en la siguiente solicitud. Si la consulta falla por indisponibilidad o la respuesta no se puede interpretar, la operación se detiene con 503. Esto añade una llamada de red por petición y hace que la API dependa de Keycloak en tiempo real.

El [adaptador](../src/main/java/pe/secureflow/KeycloakSessions.java) usa la API de cuenta de Keycloak 26.8.4 con el token del propio usuario. La aplicación no recibe credenciales de administración. El rol de cuenta `manage-account` permite otras operaciones de autogestión además del cierre. Antes de producción se debe revisar el alcance del cliente web, especialmente los cambios de credenciales y la política de segundo factor. Las llamadas internas de la demo circulan por HTTP en la red de Compose.

```mermaid
sequenceDiagram
    participant A as Perfil actual
    participant S as SecureFlow
    participant K as Keycloak
    participant P as PostgreSQL
    participant B as Segundo perfil
    A->>S: Confirmar cierre
    S->>K: Consultar sesiones de la cuenta
    K-->>S: Sesiones activas
    alt Otra sesión de la misma cuenta
      S->>K: Cerrar la sesión elegida
      K-->>S: Cierre confirmado
      S->>P: Registrar REMOTE_LOGOUT
      S-->>A: HTTP 204
      B->>S: Nueva solicitud
      S->>K: Comprobar vigencia
      K-->>S: Sesión ausente o token rechazado
      S-->>B: HTTP 401
    else Actual o ajena
      S-->>A: HTTP 409 o 404
    end
```

Las sesiones representan inicios de sesión en Keycloak y pueden abarcar más de una aplicación del dominio. El panel no incluye IP. El registro de auditoría guarda usuario, sede, instante y acción, sin guardar identificadores de sesión ni tokens. El cierre externo y el registro en PostgreSQL son operaciones separadas. Si la escritura falla después del cierre, la sesión seguirá cerrada y podrá faltar el evento. El contenido ya entregado y las peticiones en curso no se pueden retirar retroactivamente.

## Detección de lecturas bloqueadas

El [panel de seguridad](../src/main/java/pe/secureflow/SecurityController.java) se limita a la sede del auditor. Cuenta eventos `BLOCKED`, `ACCESSED` y `REMOTE_LOGOUT` durante las últimas 24 horas. Agrupa los bloqueos por nombre de usuario en los últimos cinco minutos y muestra hasta 100 cuentas que alcancen tres intentos. El inicio de la ventana queda excluido y el fin incluido. Al avanzar el reloj, las alertas desaparecen y los eventos se conservan. Este cálculo depende de que los nombres de usuario se mantengan estables.

Una lectura bloqueada puede deberse a la ausencia de un permiso vigente o a una restricción de la política de acceso. Las solicitudes y aprobaciones bloqueadas tienen sus propios eventos y quedan fuera de este contador. Las alertas sirven para revisión humana. No bloquean cuentas automáticamente ni se envían fuera del panel.

## Actualizar el dominio existente

La importación de inicio conserva los dominios que ya existen. Para mantener la información de una instalación de fase 1, un administrador del laboratorio puede aplicar estos cambios en el dominio `secureflow` siguiendo el [JSON de referencia](../infra/keycloak/secureflow-realm.json).

1. Asignar los roles de cliente `account` llamados `view-profile` y `manage-account` a los cuatro usuarios de demostración.
2. Incluir ambos roles de `account` en los permisos de alcance del cliente `secureflow-web`. Conservar los roles de sede y función. Mantener `fullScopeAllowed` desactivado.
3. Reconstruir el servicio desde la raíz del repositorio con `docker compose up -d --build`. Cerrar las sesiones anteriores e ingresar de nuevo para obtener un token con los cambios.
4. Verificar que **Mis sesiones** muestre la sesión actual. Si se prefiere probar desde cero, el [README](../README.md) explica cómo crear un proyecto de Compose independiente.

## Credenciales de PostgreSQL

El servicio `schema` ejecuta [el esquema](../src/main/resources/schema.sql) y [los permisos](../infra/vault/roles.sql) en una transacción antes del arranque de Vault. La API ya no ejecuta migraciones. Su contenedor recibe la dirección de PostgreSQL, la dirección de Vault y un volumen de solo lectura con la identidad AppRole.

| Identidad | Alcance |
| --- | --- |
| `secureflow` | Cuenta administrativa de PostgreSQL que inicializa y migra el esquema |
| `sf_rotator` | Cuenta del motor de Vault. Puede ejecutar `public.rotate_runtime(text)`. La función fija el usuario de destino, restringe el esquema de búsqueda y escapa la contraseña como literal |
| `sf_runtime` | Cuenta JDBC. Puede consultar e insertar registros y actualizar las columnas operativas. No puede borrar eventos ni modificar su actor, sede, hora o acción |
| AppRole `secureflow` | [Política de lectura](../infra/vault/runtime.hcl) sobre `database/static-creds/secureflow`. Cada inicio emite un token con un uso y una vigencia inicial de 60 segundos |

```mermaid
sequenceDiagram
    participant API as API Java
    participant V as Vault
    participant PG as PostgreSQL
    V->>PG: Cambiar clave de sf_runtime
    API->>V: Iniciar sesión con AppRole
    V-->>API: Token de un uso
    API->>V: Leer credencial de sf_runtime
    V-->>API: Credencial actual
    alt Cambió la clave
        API->>PG: Abrir conexión de prueba
        alt Conexión válida
            API->>API: Renovar conexiones de HikariCP
        else Conexión rechazada
            API->>API: Conservar el grupo actual y reintentar
        end
    else Misma clave
        API->>API: Registrar la última verificación
    end
```

[El arranque](../infra/vault/start.sh) registra un rol estático con rotación cada 24 horas. La clave cambia también al registrar el rol tras cada reinicio de Vault. Se reemplaza el archivo de AppRole de manera atómica. [El cliente](../src/main/java/pe/secureflow/VaultClient.java) lo relee en cada ciclo. El identificador secreto de AppRole es reutilizable en esta demo y debe protegerse aunque cada token admita una sola lectura.

[El gestor de conexiones](../src/main/java/pe/secureflow/VaultPool.java) requiere una credencial válida para iniciar la API. Al detectar una nueva, comprueba el acceso con una conexión independiente, cambia la contraseña del grupo y retira las conexiones ociosas. Las que están en uso se retiran al devolverlas. El contador mide cambios observados y aplicados por el proceso. Varias rotaciones entre sondeos pueden reflejarse como un único cambio.

Si Vault deja de responder, la API conserva el grupo y reintenta cinco segundos después de terminar cada revisión. El panel del auditor indica el último resultado y la hora de la última verificación correcta. Si la clave cambia durante la interrupción, la apertura de conexiones nuevas puede fallar hasta recuperar la sincronización. El indicador corresponde a la instancia completa y los datos de auditoría se mantienen separados por sede.

## Entrega y procesamiento de eventos

```mermaid
flowchart TD
    A["API de acceso"] -->|"Decisión y auditoría"| P[("PostgreSQL · audit_event")]
    P -->|"Pendientes"| W["Publicador"]
    W -->|"Sede, ID y contexto de traza"| K["Kafka · secureflow.audit.v1"]
    K --> C["Consumidor"]
    C -->|"Marcar y contar en una transacción"| R[("PostgreSQL · audit_totals")]
    C -->|"Marcar como procesado"| P
    U["Auditor"] --> F["Panel de eventos"]
    F -->|"Estado y versión"| P
    F -->|"Consultar desglose"| D[("Redis · 60 s")]
    F -->|"Sin caché o sin conexión"| R
```

### Publicación

La [tabla de auditoría](../src/main/resources/schema.sql) también funciona como bandeja de salida transaccional. Cada fila nueva o anterior a la fase 3 queda pendiente mientras `projected_at` sea nulo. La API no necesita publicar en Kafka para guardar una decisión. El cierre de sesión de Keycloak sigue siendo una operación externa que se registra después de recibir confirmación.

El [publicador](../src/main/java/pe/secureflow/AuditStream.java) consulta hasta 32 filas disponibles, con 750 ms entre ejecuciones. [AuditOutbox](../src/main/java/pe/secureflow/AuditOutbox.java) reserva cada fila con una actualización condicional durante 10 segundos, sin mantener un bloqueo de PostgreSQL mientras espera a Kafka. Tras una confirmación de publicación, `published_at` registra el instante y se pospone una posible nueva entrega por 120 segundos. Si el consumidor aún no ha terminado al vencer ese plazo, la fila vuelve a quedar disponible.

El mensaje usa la sede como clave y el ID decimal del evento como valor en el tema `secureflow.audit.v1`. Los usuarios, motivos de solicitud, credenciales y tokens quedan fuera de Kafka. La versión pertenece al nombre del tema. El consumidor descarta identificadores no válidos y no aplica un ID de una sede distinta.

### Entregas repetidas

El [consumidor](../src/main/java/pe/secureflow/AuditProjection.java) busca la acción original en PostgreSQL. El primer procesamiento marca la fila y suma uno al contador de sede y acción dentro de la misma transacción. Una excepción revierte ambos cambios. La confirmación del registro en Kafka ocurre después del retorno del consumidor.

Si el proceso se detiene entre la escritura y la confirmación, el mensaje puede llegar otra vez. La condición `projected_at IS NULL` impide volver a sumar. La recepción repetida incrementa `duplicates`. Este diseño admite entregas repetidas y protege el contador de negocio. Los errores persistentes de procesamiento requieren intervención porque los reintentos de base de datos pueden detener el avance de una partición.

### Lectura del panel

El [controlador de eventos](../src/main/java/pe/secureflow/EventDashboard.java) verifica el perfil de auditor y obtiene la sede desde el JWT. Con una lectura consistente de PostgreSQL calcula el total histórico, las filas procesadas, las filas con más de un intento y el número de repeticiones descartadas. El panel calcula los pendientes como la diferencia entre el total y las procesadas.

El desglose por tipo se guarda durante 60 segundos con una clave de la forma `secureflow:v1:totals:piura:11`. El último componente es el número de filas procesadas. Al añadir una se usa otra clave. Esto presupone un historial creciente. Si se restaura la base o se reconstruyen los totales en una operación administrativa, hay que invalidar las claves existentes o dejar que caduquen.

| Fuente mostrada | Comportamiento |
| --- | --- |
| Redis | El desglose de esa sede y versión estaba disponible, se pudo interpretar y la suma coincidía |
| PostgreSQL | Se leyó la tabla de contadores y se actualizó la caché |
| PostgreSQL · Redis sin conexión | La caché falló y se usó la tabla de contadores |

Los permisos, las sesiones y las alertas de cinco minutos se siguen consultando por sus rutas originales. La caché almacena únicamente el desglose del panel de eventos. La ruta de salud del servicio permite que la API siga disponible durante fallos de Kafka o Redis. Para comprobar la entrega hay que observar el consumo y los pendientes.

## Observabilidad

```mermaid
flowchart TD
    A["API y consumidor Java"] -->|"Lectura agregada"| DB[("PostgreSQL")]
    P["Prometheus"] -->|"Consulta cada 2 s"| A
    A -->|"OTLP por HTTP"| J["Jaeger"]
    P --> R["Evaluación de alertas"]
    G["Grafana · localhost:3000"] -->|"PromQL"| P
    G -->|"Consulta por ID"| J
```

[Micrometer](../src/main/java/pe/secureflow/OperationsMetrics.java) toma una instantánea global de la auditoría cada dos segundos. La consulta de Prometheus lee valores en memoria. Si falla la lectura SQL, el indicador `secureflow_audit_readable` vale cero y los contadores se presentan como valores no disponibles. Un error de lectura no equivale a una cola vacía. La consulta recorre el historial y debe revisarse antes de aumentar el volumen o el número de réplicas.

Los contadores de procesados, pendientes y eventos con reintento cuentan filas. El de duplicados suma entregas repetidas. La serie de latencia calcula el percentil 95 a partir de los histogramas HTTP de las rutas `/api/` durante 30 segundos. Sin tráfico reciente puede quedar un intervalo sin datos. Los resultados del panel de operación incluyen todas las sedes. Los perfiles y consultas del panel de auditoría siguen limitados por sede.

### Cómo se conserva una traza

[El filtro de OpenTelemetry](../src/main/java/pe/secureflow/AuditTracing.java) genera una traza propia para la solicitud que llega a la API y devuelve el identificador en `X-Trace-Id`. No acepta el contexto de traza del navegador. La auditoría guarda `traceparent` junto al evento. Es una columna opcional para conservar los registros anteriores.

1. `api.request` guarda el resultado HTTP, incluido un 403 por falta de permiso.
2. Cada intento de `audit.publish` recupera el contexto de la fila y escribe su propio `traceparent` en la cabecera de Kafka.
3. `audit.project` utiliza esa cabecera para enlazar la entrega con su publicación. Si falta o es inválida se inicia una traza independiente. La autorización y la deduplicación no dependen del contenido de la traza.

La API y el consumidor comparten proceso en la demo. Los límites asíncronos son la fila pendiente y el mensaje de Kafka. La exportación usa lotes y una cola limitada en memoria. Puede perder trazas si Jaeger no responde. PostgreSQL sigue siendo el registro de auditoría. Las trazas excluyen cuerpos, JWT, cabeceras de autenticación, datos de sesión, nombres y motivos.

### Reglas de operación

[Prometheus](../infra/monitoring/prometheus.yml) evalúa las [cuatro reglas](../infra/monitoring/rules.yml) cada dos segundos. El plazo se cuenta desde que se detecta la condición. Las pausas, los sondeos de la API y la actualización de Grafana pueden añadir demora.

| Alerta | Condición sostenida | Primera comprobación |
| --- | --- | --- |
| `SecureFlowVaultUnavailable` | Verificación de credencial fallida durante 4 s | Estado de Vault y última verificación en Seguridad |
| `SecureFlowAuditBacklog` | Algún evento pendiente durante 6 s | Comparar pendientes y reintentos, revisar Kafka y el consumidor |
| `SecureFlowAuditReadFailed` | Sin lectura correcta del agregado durante 10 s | Conectividad y permisos de PostgreSQL |
| `SecureFlowScrapeDown` | Prometheus sin poder leer la API durante 20 s | Estado de la API y conectividad interna al puerto 9091 |

El panel muestra las alertas activas y su historial. No hay notificaciones externas configuradas. Los umbrales breves se eligieron para el laboratorio. La alerta de pendientes también puede dispararse si la cola nunca llega a vaciarse con tráfico sostenido.

Prometheus, Jaeger y el puerto de gestión de Spring quedan dentro de la red de Compose. Grafana requiere autenticación y solo publica el puerto 3000 en la interfaz local. Los datos de operación son temporales. Prometheus retiene seis horas y Jaeger conserva hasta 5 000 trazas en memoria. Las credenciales del administrador de Grafana se generan por separado en `.secrets/grafana.env`.

## Contrato HTTP

| Método y ruta | Quién puede usarla | Resultado |
| --- | --- | --- |
| `GET /actuator/health` | Público | Salud de la aplicación y la conexión de datos |
| `GET /api/me` | Cualquier perfil válido | Usuario, rol y sede |
| `GET /api/requests` | Cualquier perfil válido | Solicitudes propias o de la sede según perfil |
| `POST /api/requests` | Analista | 201 y un ID. Requiere `purpose` de 8 a 160 caracteres y `minutes` de 15, 30 o 60 |
| `POST /api/requests/{id}/{decision}` | Supervisor | 204 para `APPROVE`, `DENY` o `REVOKE` |
| `GET /api/reconciliation` | Analista con permiso vigente | Lote de ejemplo y totales |
| `GET /api/audit` | Auditor | Eventos recientes de la sede |
| `GET /api/security/policy` | Todos los perfiles | Contexto de la propia cuenta y límites de su sede |
| `GET /api/security/sessions` | Todos los perfiles | Sesiones de la cuenta autenticada |
| `DELETE /api/security/sessions/{id}` | Titular | 204 al cerrar otra sesión, 409 para la actual y 404 si no pertenece a la lista |
| `GET /api/security/summary` | Auditor | Indicadores y alertas de su sede |
| `GET /api/security/credentials` | Auditor | Estado de la última comprobación, última hora correcta y rotaciones aplicadas por la instancia |
| `GET /api/security/events` | Auditor | Estado histórico, contadores y origen del desglose de la sede |

Los códigos de error distinguen datos inválidos (400), ausencia de autenticación (401), falta de permiso (403), solicitud inexistente o fuera del ámbito del supervisor (404) y conflicto de estado (409).

## Límites del laboratorio

Compose usa un único broker de Kafka en modo KRaft, un grupo de consumo y una caché Redis sin persistencia. Ambos servicios se comunican dentro de la red de Compose, sin puertos publicados, autenticación ni TLS. La demostración comprueba interrupciones transitorias, sin simular la pérdida permanente de PostgreSQL, el fallo de un clúster replicado ni cargas de producción. El conteo del historial por sede y la publicación secuencial son puntos que deben medirse antes de escalar.

La demo utiliza HTTP en la interfaz local, Keycloak en modo de desarrollo, una sola aplicación y un esquema de datos compartido. Los eventos pueden modificarse desde una cuenta con privilegios en la base. Vault usa un servidor de desarrollo en memoria. La clave de arranque y la de `sf_rotator` se guardan en `.secrets/`. Las cuentas iniciales de PostgreSQL y Keycloak siguen en `.env`. Quien administra Docker o el equipo local tiene control de estos archivos y del volumen de AppRole. Evita compartirlos, copiar la salida de `docker compose config` o utilizar datos reales.

Para operar con información real quedan pendientes TLS, Vault persistente con gestión externa de su arranque, identidad de carga de trabajo de corta duración, un almacén de identidad de producción, auditoría resistente a modificaciones, notificaciones, retención y recuperación probada.
