# SecureFlow en Azure

[Inicio](../README.md) · [Evidencias](pruebas.md#verificación-de-la-fase-7) · [Terraform](../infra/azure) · [GitHub Actions](../.github/workflows/ci.yml)

**Estado de la fase 7**. Se validó la configuración con recursos simulados. Las pruebas de navegador usaron Docker Compose. No hay una URL de Azure publicada. La creación de recursos, la propagación de permisos y la conectividad desde la red privada requieren una suscripción de prueba.

## Arquitectura propuesta

```mermaid
flowchart TD
    G["GitHub Actions con OIDC"] --> T["Terraform y estado en Blob"]
    G -->|"Imagen verificada"| R["Azure Container Registry"]
    T --> E["Entorno interno de Container Apps"]
    U["Usuario en la red privada"] --> D["DNS privado"]
    D -->|"HTTPS"| E
    E --> A["SecureFlow en el puerto 8080"]
    A -->|"Identidad administrada"| R
    A -->|"Referencias a secretos"| K["Azure Key Vault"]
    A -->|"AppRole"| V["HashiCorp Vault"]
    V -->|"Rotación"| P["PostgreSQL"]
    A -->|"TLS"| P
    A --> I["Keycloak"]
    A --> S["Kafka y Redis"]
```

El entorno usa un balanceador interno y deshabilita el acceso público. En la aplicación, `external_enabled = true` permite el acceso desde la VNet al entorno. Solo se enruta el puerto 8080. El puerto de administración 9091 permanece fuera del ingreso. El DNS privado vincula el dominio del entorno con la VNet de la subred y su registro comodín apunta a la IP interna.

El [módulo de plataforma](../infra/azure/platform.tf) crea el registro Basic, una bóveda dedicada con RBAC y protección contra purga, una identidad de usuario, dos asignaciones de rol, el entorno y sus recursos DNS. Los endpoints de ACR y Key Vault conservan el acceso de red público autenticado. Si tu política exige puntos de conexión privados para estos servicios, adapta el diseño antes de habilitar el despliegue.

El [módulo de aplicación](../infra/azure/service.tf) mantiene una réplica de 1 vCPU y 2 GiB para que funcionen el consumidor de Kafka y las tareas periódicas. Esta capacidad carece de redundancia. El arranque y la actividad se comprueban por TCP. La disponibilidad se comprueba en `/actuator/health`. Los servicios de datos, el sistema de identidad y la pila de observabilidad del laboratorio se administran por separado.

## Validación sin suscripción

**Terminal nueva, en la raíz del proyecto**. Con Bash, Python 3 y Terraform 1.12.2 se pueden repetir las comprobaciones. La inicialización descarga el proveedor AzureRM 4.50.0 fijado en el archivo de bloqueo. No configura el estado remoto. El archivo de pruebas declara `mock_provider "azurerm"` y todos los escenarios usan `command = plan`.

```sh
bash -n scripts/azure/deploy.sh
python3 scripts/azure/test_guard.py -v
python3 scripts/azure/test_deploy.py -v
terraform -chdir=infra/azure fmt -check -recursive
terraform -chdir=infra/azure init -backend=false -input=false -lockfile=readonly
terraform -chdir=infra/azure validate
terraform -chdir=infra/azure test
```

En GitHub, **Actions → SecureFlow CI → Run workflow → validate** ejecuta también los controles de seguridad, la compilación, las pruebas Java y la integración en navegador. Deja vacía la confirmación.

## Preparación para una suscripción de prueba

Los siguientes pasos son opcionales y pueden generar cargos. Antes de habilitarlos, define presupuesto, responsables, plazo de uso y procedimiento de eliminación. La suscripción debe tener registrados los proveedores necesarios, entre ellos Microsoft.App, Microsoft.Network, Microsoft.KeyVault, Microsoft.ContainerRegistry y Microsoft.ManagedIdentity.

1. Prepara un grupo de recursos y una subred dedicada y delegada a `Microsoft.App/environments` en la misma región. Reserva espacio suficiente, por ejemplo una subred /24. Verifica las rutas, la resolución de DNS y la salida hacia los servicios requeridos. Si usas DNS propio, configura el reenvío de la zona privada.
2. Prepara una cuenta de almacenamiento y un contenedor Blob privado para el estado. Reserva la clave `secureflow/azure.tfstate` exclusivamente para este entorno. El ejecutor debe alcanzar el endpoint Blob. Protege el acceso a todo el estado y sus versiones.
3. Crea el entorno `azure` en GitHub con revisión obligatoria y acceso exclusivo desde la rama protegida `main`. Configura una credencial federada de Microsoft Entra para el emisor `https://token.actions.githubusercontent.com`, audiencia `api://AzureADTokenExchange` y sujeto `repo:GianSandoval5/secureflow-architect:environment:azure`. Si cambias el propietario o nombre del repositorio, ajusta el sujeto.
4. Limita la identidad de despliegue al grupo de prueba, a la unión de la subred y al vínculo de red, a la creación de las dos asignaciones RBAC previstas y al estado Blob (`Storage Blob Data Contributor` sobre el contenedor). Para publicar requiere `AcrPush` en el registro. No concedas al servicio las credenciales del ejecutor.
5. Configura las variables del entorno. Activa `AZURE_ENABLED` únicamente con el entorno protegido y el presupuesto aprobado.

| Variable | Contenido |
| --- | --- |
| `AZURE_CLIENT_ID`, `AZURE_TENANT_ID`, `AZURE_SUBSCRIPTION_ID` | Identificadores de la aplicación federada, directorio y suscripción |
| `STATE_ACCOUNT`, `STATE_CONTAINER` | Nombre de la cuenta y del contenedor de estado |
| `AZURE_PLATFORM` | Objeto JSON con grupo, región, sufijo único y subred |
| `AZURE_SERVICES` | Objeto JSON con cinco nombres DNS. Solo se necesita para `release` |
| `AZURE_ENABLED` | El valor exacto `true` permite el paso de autenticación tras la revisión |

Ejemplo de `AZURE_PLATFORM` con identificadores ficticios

```json
{
  "suffix": "demo7pe",
  "location": "eastus",
  "resource_group": "rg-secureflow",
  "subnet_id": "/subscriptions/11111111-1111-1111-1111-111111111111/resourceGroups/rg-net/providers/Microsoft.Network/virtualNetworks/lab/subnets/apps"
}
```

Ejemplo de `AZURE_SERVICES` con dominios de prueba

```json
{
  "keycloak": "login.example.org",
  "vault": "vault.example.org",
  "postgres": "db.example.org",
  "kafka": "broker.example.org",
  "redis": "cache.example.org"
}
```

## Puesta en marcha controlada

### 1. Plataforma

En **Run workflow**, elige `main`, operación `platform` y confirmación `APPLY-SECUREFLOW`. La aprobación del entorno da paso a la ejecución automática del plan, incluida su aplicación. GitHub pide la aprobación antes de generar el plan real. La [política](../scripts/azure/guard.py) rechaza planes incompletos, eliminaciones y reemplazos. La opción `platform` sirve para la preparación inicial. Una vez creada la aplicación, su protección contra destrucción impide retirarla por omitir el digest.

Consulta las salidas `private_origin`, `vault` y `registry`. Espera la propagación de RBAC. Comprueba que el registro use el modo de permisos RBAC de registro compatible con `AcrPull` y la autenticación mediante tokens de audiencia ARM. Este diseño no asigna los roles de repositorio del modo ABAC.

### 2. Dependencias y secretos

Comprueba las conexiones desde la VNet con certificados de confianza para la JVM. Los hosts se pasan sin rutas, puertos ni contraseñas. La identidad administrada recibe `AcrPull` en el registro y `Key Vault Secrets User` en la bóveda dedicada. Reserva esta bóveda para estos tres secretos, que deben cargarse fuera de Git y de Terraform.

| Secreto | Uso |
| --- | --- |
| `approle` | JSON de AppRole con `role_id` y `secret_id`. El proceso lo lee de `/identity/approle` en cada inicio de sesión con Vault |
| `kafka-jaas` | Configuración JAAS completa de Kafka para SASL/PLAIN sobre TLS |
| `cache-password` | Credencial del usuario predeterminado de Redis sobre TLS |

El volumen de tipo Secret contiene los tres secretos del contenedor. Kafka y Redis también reciben sus referencias en variables de entorno. Los identificadores en Key Vault no fijan una versión. Verifica que la revisión activa reciba las rotaciones antes de invalidar las credenciales anteriores.

- **Keycloak por HTTPS**. Configura el dominio `secureflow` y el cliente público `secureflow-web` con PKCE S256, audiencia `secureflow-api`, roles y permisos de sesiones del [modelo local](../infra/keycloak/secureflow-realm.json). Usa `private_origin` como origen permitido y añade la barra final para las URL de retorno y cierre de sesión. Evita importar usuarios de demostración. El navegador y la API deben alcanzar el mismo host.
- **PostgreSQL en 5432**. Prepara la base `secureflow`, revisa el [esquema](../src/main/resources/schema.sql) y los [permisos](../infra/vault/roles.sql) con el administrador de la base. Verifica que la rotación de `sf_runtime` sea compatible con los permisos del servidor. La aplicación utiliza `sslmode=verify-full`.
- **HashiCorp Vault por HTTPS**. Configura AppRole con la [política de lectura](../infra/vault/runtime.hcl), el motor `database` y el rol estático `secureflow`. El cliente renueva el acceso cada cinco segundos. Prevé la renovación del SecretID antes de que expire o agote sus usos. Mantén TLS también entre Vault y PostgreSQL. El arranque local en modo de desarrollo queda limitado a Docker Compose.
- **Kafka en 9093**. Habilita SASL_SSL, el tópico `secureflow.audit.v1`, el grupo `secureflow-audit-v1` y permisos para consumo y producción idempotente. Los nombres anunciados por los brokers deben resolverse desde la red privada.
- **Redis en 6380**. Verifica la autenticación y el certificado. Ante una caída temporal, la aplicación consulta PostgreSQL.

### 3. Publicación y comprobación

Selecciona `release` en `main` con la misma confirmación y revisión. El flujo guarda por un día el archivo Docker de la imagen que superó la integración. El [script de despliegue](../scripts/azure/deploy.sh) comprueba el ID local, publica en ACR y vuelve a descargar por digest. Si el ID cambia, se detiene antes de aplicar Terraform. Una publicación puede dejar una imagen en el registro aunque un paso posterior falle. Si debes repetirla, inicia una ejecución completa para regenerar el archivo.

El plan de publicación solo admite cambios de la aplicación y verifica el digest, la identidad y el ingreso HTTPS. El flujo compara la última revisión con la última disponible en Azure. Esto no comprueba una sesión de usuario. Desde la red privada, sustituye el valor de ejemplo por la salida `private_origin`.

**Terminal nueva con acceso a la VNet, cualquier carpeta**

```sh
origin=https://sf-demo7pe.example.eastus.azurecontainerapps.io
curl -fsS "$origin/actuator/health"
curl -fsS "$origin/auth/config"
curl -s -o /dev/null -w '%{http_code}\n' "$origin/api/me"
```

Espera estado `UP`, el origen de Keycloak y código 401 en la consulta sin token. Prueba después inicio de sesión, aprobación, revocación y auditoría con usuarios de prueba. Si una revisión falla, conserva la anterior disponible, revisa los eventos y revierte el cambio en Git para publicar otra imagen verificada. No hay destrucción ni reversión automática. Desactivar `AZURE_ENABLED` evita nuevas operaciones, pero los recursos existentes siguen generando cargos. Para retirar el entorno se requiere revisar el estado, la protección `prevent_destroy` y la retención de Key Vault con el responsable de la suscripción.

## Referencias

[Estado remoto con OIDC](https://developer.hashicorp.com/terraform/language/backend/azurerm) · [Red de Container Apps](https://learn.microsoft.com/azure/container-apps/workload-profiles-manage-cli) · [Referencias a Key Vault](https://learn.microsoft.com/azure/container-apps/manage-secrets) · [Permisos de ACR](https://learn.microsoft.com/azure/container-registry/container-registry-rbac-built-in-roles-overview)
