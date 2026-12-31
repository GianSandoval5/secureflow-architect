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

Los códigos de error distinguen datos inválidos (400), ausencia de autenticación (401), falta de permiso (403), solicitud inexistente o fuera del ámbito del supervisor (404) y conflicto de estado (409).

## Límites del laboratorio

La demo utiliza HTTP en la interfaz local, Keycloak en modo de desarrollo, una sola aplicación y un esquema de datos compartido. Los eventos pueden modificarse desde una cuenta con privilegios en la base. Para operar con información real quedan pendientes TLS, gestión externa de secretos, un almacén de identidad para producción, mínimo privilegio en PostgreSQL, auditoría resistente a modificaciones, alertas, retención y recuperación probada.
