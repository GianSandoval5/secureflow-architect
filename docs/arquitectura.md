# Arquitectura de SecureFlow

[Inicio](../README.md) · [Pruebas](pruebas.md) · [Políticas en Java](../src/main/java/pe/secureflow/AccessController.java) · [Dominio de Keycloak](../infra/keycloak/secureflow-realm.json)

## Identidad y autorización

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

Las lecturas bloqueadas corresponden al informe protegido solicitado por un analista sin permiso vigente. Las alertas sirven para revisión humana. No bloquean cuentas automáticamente ni se envían fuera del panel.

## Actualizar el dominio existente

La importación de inicio conserva los dominios que ya existen. Para mantener la información de una instalación de fase 1, un administrador del laboratorio puede aplicar estos cambios en el dominio `secureflow` siguiendo el [JSON de referencia](../infra/keycloak/secureflow-realm.json).

1. Asignar los roles de cliente `account` llamados `view-profile` y `manage-account` a los cuatro usuarios de demostración.
2. Incluir ambos roles de `account` en los permisos de alcance del cliente `secureflow-web`. Conservar los roles de sede y función. Mantener `fullScopeAllowed` desactivado.
3. Reconstruir el servicio desde la raíz del repositorio con `docker compose up -d --build`. Cerrar las sesiones anteriores e ingresar de nuevo para obtener un token con los cambios.
4. Verificar que **Mis sesiones** muestre la sesión actual. Si se prefiere probar desde cero, el [README](../README.md) explica cómo crear un proyecto de Compose independiente.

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
| `GET /api/security/sessions` | Todos los perfiles | Sesiones de la cuenta autenticada |
| `DELETE /api/security/sessions/{id}` | Titular | 204 al cerrar otra sesión, 409 para la actual y 404 si no pertenece a la lista |
| `GET /api/security/summary` | Auditor | Indicadores y alertas de su sede |

Los códigos de error distinguen datos inválidos (400), ausencia de autenticación (401), falta de permiso (403), solicitud inexistente o fuera del ámbito del supervisor (404) y conflicto de estado (409).

## Límites del laboratorio

La demo utiliza HTTP en la interfaz local, Keycloak en modo de desarrollo, una sola aplicación y un esquema de datos compartido. Los eventos pueden modificarse desde una cuenta con privilegios en la base. Para operar con información real quedan pendientes TLS, gestión externa de secretos, un almacén de identidad para producción, mínimo privilegio en PostgreSQL, auditoría resistente a modificaciones, notificaciones externas, retención y recuperación probada.
