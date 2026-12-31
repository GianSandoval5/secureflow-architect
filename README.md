# SecureFlow Architect

[![SecureFlow CI](https://github.com/GianSandoval5/secureflow-architect/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/GianSandoval5/secureflow-architect/actions/workflows/ci.yml)

**Acceso temporal a un informe de conciliaciones bancarias.** Un analista justifica la lectura, un supervisor de su sede decide y un auditor puede reconstruir lo ocurrido. El permiso dura 15, 30 o 60 minutos. Al revocarlo, la siguiente consulta queda bloqueada incluso con la sesión del analista abierta.

[Arquitectura y reglas](docs/arquitectura.md) · [Pruebas y cobertura](docs/pruebas.md) · [Analista](docs/img/analista.png) · [Auditoría](docs/img/auditoria.png) · [Vista móvil](docs/img/movil.png)

![Bandeja del supervisor en Piura con una solicitud pendiente y otra revocada](docs/img/supervisor.png)

**[Verificación en GitHub Actions](https://github.com/GianSandoval5/secureflow-architect/actions/runs/52936585072)** · 3 trabajos aprobados · 16 pruebas de API · 95,24 % de cobertura de líneas Java en local · Recorrido completo con Chromium y Keycloak

## Probar el caso en tu computadora

Necesitas Git, Python 3 y Docker con Compose v2. Deja libres los puertos 8080 y 8180. La aplicación y las cuentas de ejemplo están pensadas para un laboratorio local con datos ficticios.

**Terminal nueva, desde tu carpeta de proyectos**

```sh
git clone https://github.com/GianSandoval5/secureflow-architect.git
cd secureflow-architect
python3 scripts/setup.py
docker compose up -d --build
docker compose ps
```

Espera a que respondan [la API](http://localhost:8080/actuator/health) y [el dominio de Keycloak](http://localhost:8180/realms/secureflow). Abre **[SecureFlow en localhost](http://localhost:8080/)** y selecciona **Ingresar con Keycloak**. Utiliza `localhost` tal como aparece en el enlace para que coincida con la dirección de retorno registrada.

El script genera claves aleatorias y conserva el archivo `.env` si ya existe. Ábrelo en privado para consultar las contraseñas. Los nombres de la primera columna son los usuarios de inicio de sesión.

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

## Componentes

| Componente | Implementación |
| --- | --- |
| Interfaz | Angular 22, TypeScript y Keycloak JS. La aplicación compilada se sirve desde Spring Boot |
| Identidad | Keycloak 26.8.4, OpenID Connect, código de autorización con PKCE y segundo factor TOTP para Bruno |
| Autorización | Java 21 y Spring Security. Rol, sede, titular, estado y vigencia del permiso |
| Datos | PostgreSQL 16, Spring JDBC y transacciones para las decisiones y sus eventos |
| Calidad | JUnit, MockMvc, JaCoCo, Playwright, Docker Compose y GitHub Actions |

### Detener y volver a iniciar

**Misma terminal, desde la raíz del repositorio**

```sh
docker compose down
docker compose up -d --no-build
```

Los volúmenes conservan las cuentas, el segundo factor, los permisos y el historial. Usa `docker compose up -d --build` después de actualizar el código. Keycloak importa el dominio al crearlo. Cambiar las variables de entorno después del primer inicio no actualiza las contraseñas almacenadas.

## Alcance de la primera versión

La demo permite probar autenticación, autorización temporal y auditoría. Keycloak se ejecuta en modo de desarrollo con almacenamiento local. El informe contiene datos sintéticos. No expongas esta instalación a Internet ni uses credenciales reales.

El siguiente paso propuesto es administrar sesiones activas y registrar alertas de accesos anómalos. La integración con Kafka, Redis, Vault, observabilidad y el despliegue en Azure quedan para fases posteriores.

**Gian Sandoval** · Software Architect

[GitHub](https://github.com/GianSandoval5) · [LinkedIn](https://www.linkedin.com/in/giansandoval/) · [Web](https://giansandoval.com)
