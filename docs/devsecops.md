# Controles de seguridad de SecureFlow

[Inicio](../README.md) · [Evidencias](pruebas.md#verificación-de-la-fase-6) · [Pipeline](../.github/workflows/ci.yml)

## Qué detiene una compilación

El flujo comprueba primero el historial y la definición de la imagen. Para los cambios de código se ejecutan después cuatro trabajos en paralelo. La imagen local del trabajo de integración se analiza antes de levantar los servicios. Los envíos a GitHub y las solicitudes de cambio solo validan. La [publicación en Azure](azure.md) requiere una solicitud manual explícita desde `main` y que el entorno esté habilitado.

```mermaid
flowchart TD
    S["Historial, Dockerfile y pruebas de control"] --> C{"¿Requiere compilación?"}
    C -->|"Solo documentación en main"| D["Fin de la revisión"]
    C -->|"Sí"| A["Java, JaCoCo y SpotBugs"]
    C -->|"Sí"| F["Terraform y simulación de despliegue"]
    C -->|"Sí"| W["Angular y npm audit"]
    C -->|"Sí"| B["Construir la imagen de la aplicación"]
    B --> T["Trivy y CycloneDX"]
    T --> I["Comprobar el contenedor en ejecución"]
    I --> E["Chromium y recuperación de servicios"]
    E --> K["Carga y recuperación de Redis con k6"]
```

| Control | Criterio de rechazo |
| --- | --- |
| Gitleaks | Historial incompleto, detección en Git o fallo del escáner. La salida oculta el material detectado |
| Trivy sobre Dockerfile | Cualquier regla incumplida o informe sin comprobaciones |
| Java | Fallo de pruebas, cobertura de líneas inferior al 85 % o hallazgos de SpotBugs con confianza media o alta, incluido Find Security Bugs |
| Angular | Fallo de instalación, compilación o `npm audit --audit-level=high` |
| Trivy sobre la imagen de `app` | Cualquier hallazgo alto o crítico, incluso sin corrección publicada. Se registran las demás severidades |
| Inventario | Imagen distinta, ausencia de paquetes del sistema, del servicio, de Spring Boot o del cliente Kafka. También se valida la presencia de estos componentes en CycloneDX |
| Ejecución | Usuario inesperado, contenedor privilegiado, capacidades adicionales, raíz escribible, elevación de privilegios permitida, identidad AppRole escribible o variables administrativas prohibidas |
| Infraestructura | Formato, validación del proveedor, planes simulados o pruebas de política y despliegue fallidos |
| Integración | Error del recorrido de navegador, reglas de Prometheus, rotación, recuperación o estado de salud del contenedor |
| [Rendimiento](rendimiento.md#criterios-de-aceptación) | Errores HTTP, resultados incorrectos, origen de datos inesperado o incumplimiento de los umbrales de k6 |

El [instalador](../scripts/security/install.sh) verifica el SHA-256 de cada archivo antes de extraerlo. El flujo fija las acciones por revisión y las tres bases del [Dockerfile](../Dockerfile) por digest. Para actualizar una versión hay que revisar tanto el origen como el identificador de la nueva publicación.

## Cómo comprobar que los controles funcionan

El [guion de código fuente](../scripts/security/source.sh) crea un patrón de secreto aleatorio sin valor real y un Dockerfile temporal con usuario root. Ambos deben producir el código de rechazo esperado. Un error de instalación o una herramienta ausente también falla el trabajo. Las muestras se eliminan al terminar.

Las [pruebas de política](../scripts/security/test_policy.py) cambian en memoria ejemplos de configuración e inventario. Comprueban el caso permitido, los permisos excesivos, un cambio de imagen, un informe vacío y la distinción entre niveles de severidad. No necesitan iniciar contenedores privilegiados.

**Terminal nueva, raíz del repositorio, Linux x86-64**. Para ejecutar estos controles necesitas Bash, Git, Python 3, curl, tar y sha256sum. El instalador descarga herramientas solo en el directorio temporal indicado.

```sh
tools=$(mktemp -d)
bash scripts/security/install.sh "$tools"
export PATH="$tools:$PATH"
bash scripts/security/source.sh
python3 scripts/security/test_policy.py -v
```

**Misma terminal, raíz del repositorio**. Con Docker y Compose disponibles, estos comandos construyen una imagen local de prueba sin iniciar Keycloak ni crear cuentas de ejemplo.

```sh
docker build -t secureflow-check:local .
image=$(docker image inspect secureflow-check:local --format '{{.Id}}')
bash scripts/security/image.sh "$image"
```

El [análisis de la imagen](../scripts/security/image.sh) genera tres archivos en `target/security/`. El informe completo queda en `trivy.json`, el inventario en `sbom.cdx.json` y el resumen en `summary.json`. El primer análisis requiere descargar las bases de Trivy. El trabajo de integración comprueba el ID de la imagen de nuevo al arrancar el contenedor.

## Alcance y límites

El análisis de la imagen cubre los paquetes detectados del sistema operativo y las bibliotecas Java de la aplicación. Las dependencias del frontend se comprueban por separado mediante su archivo de bloqueo y npm. La lista de materiales de la imagen no representa todas las dependencias del monorepositorio. Las imágenes externas de Keycloak, Kafka, PostgreSQL, Redis, Vault y observabilidad quedan fuera de este análisis.

Los resultados corresponden a una versión de código y a las bases de datos disponibles en cada ejecución. Una compilación aprobada puede presentar hallazgos más adelante. Para repetir todos los controles sin cambiar código, utiliza **Run workflow** en GitHub Actions. El pipeline marca los fallos. Las restricciones de fusión dependen de las reglas configuradas en GitHub.
