# Rendimiento y recuperación de SecureFlow

[Inicio](../README.md) · [Código de la fase 8](https://github.com/GianSandoval5/secureflow-architect/tree/04b6b0396209086cd52ccede78e4cc23000a67e1) · [Ejecución en GitHub Actions](https://github.com/GianSandoval5/secureflow-architect/actions/runs/53071858475/job/164341021676) · [Informe de k6](https://github.com/GianSandoval5/secureflow-architect/actions/runs/53071858475/artifacts/18374710739)

**6.126 solicitudes HTTP sin errores ni respuestas inválidas.** En el laboratorio de Docker Compose, las 172 consultas al panel durante la pausa de Redis devolvieron los contadores correctos desde PostgreSQL. La primera lectura verificada desde la caché llegó 332 ms después de solicitar su reanudación.

![Latencia p95 de auditoría y del panel antes, durante y después de pausar Redis](img/rendimiento.png)

## Resultados de GitHub Actions

Las latencias se expresan en milisegundos. El p95 es el tiempo que cubre el 95 % de las respuestas de esa ruta. La tasa combina ambas rutas y se calcula con el tiempo transcurrido de cada fase.

| Fase | Sesiones | Duración prevista | Solicitudes | Solicitudes/s | Auditoría p95 | p99 | Eventos p95 | p99 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Base | 4 | 15 s | 940 | 62,22 | 23,23 | 39,39 | 31,35 | 45,36 |
| Estrés | 12 | 20 s | 3.806 | 189,41 | 23,70 | 37,31 | 28,80 | 46,17 |
| Redis en pausa | 4 | 20 s | 344 | 17,07 | 12,02 | 15,10 | 365,27 | 369,49 |
| Recuperación | 4 | 15 s | 1.036 | 68,85 | 12,16 | 17,56 | 13,59 | 22,54 |

Al pausar Redis, el p95 de eventos aumentó aproximadamente 11,7 veces respecto de la base. Esta ruta espera la respuesta de la caché antes de consultar los agregados persistentes. El tiempo de espera configurado para Redis es de 350 ms. Auditoría lee directamente de PostgreSQL. Con cuatro sesiones, la espera adicional en eventos redujo la cantidad de ciclos completos por segundo.

## Cómo se hizo la prueba

1. [Chromium](../scripts/browser.py) prepara la auditoría con usuarios sintéticos, permisos temporales, una revocación y una entrega repetida por Kafka. La sede Piura termina con 11 eventos. La operación de Lima queda fuera.
2. [El controlador de carga](../scripts/performance/run.py) abre sesiones independientes de una misma cuenta de auditoría en Keycloak. Los inicios de sesión quedan fuera de los percentiles. El proceso pasa las autorizaciones temporales a k6 en memoria. Los informes conservan solo métricas.
3. [k6](../scripts/performance/read.js) consulta `GET /api/audit` y `GET /api/security/events` secuencialmente y espera 100 ms antes de repetir. Revisa estados HTTP, actores, identificadores únicos, totales por acción y origen de datos.
4. La pausa solo se ejecuta en el proyecto desechable `secureflow-ci` de GitHub Actions. El controlador intenta reanudar Redis incluso si falla la medición. Después realiza una consulta de comprobación cada 200 ms hasta observar el resultado esperado. El tiempo medido incluye la orden de reanudación y las consultas de comprobación.

Las dos ejecuciones locales de contraste usaron procesos nativos aislados y una pausa del proceso Redis. Se registraron 6.206 y 6.254 solicitudes sin errores, con un p95 de eventos durante la pausa de 365,68 y 359,58 ms, respectivamente. Se mantienen separadas de las cifras del ejecutor de GitHub.

## Criterios de aceptación

- Cero errores HTTP y cero respuestas incorrectas. Al menos 100 ciclos completos por fase.
- Para cada ruta, p95 inferior a 1.000 ms y p99 inferior a 2.000 ms. Durante la pausa, solo la ruta de eventos admite p95 inferior a 1.500 ms y p99 inferior a 3.000 ms.
- Al menos 100 lecturas de Redis por fase normal. Durante la pausa todas las lecturas del panel deben proceder del respaldo de PostgreSQL.
- El [generador del informe](../scripts/performance/report.py) rechaza resultados incompletos, tasas incoherentes o lecturas de un origen distinto al previsto.

Estos límites son criterios de regresión de la demo. La medición usa un conjunto pequeño, sesiones de una cuenta y solo dos consultas de lectura. No determina la capacidad máxima, el tráfico de escritura ni la disponibilidad en Azure.

## Repetir y revisar

En [SecureFlow CI](https://github.com/GianSandoval5/secureflow-architect/actions/workflows/ci.yml) elige **Run workflow**, rama `main` y operación `validate`. Deja la confirmación vacía. La ejecución utiliza el código actual y publica `k6-performance` con las cuatro mediciones, `summary.json` y `report.md`. La retención de estos archivos en GitHub es temporal.

**Terminal nueva, raíz del repositorio**. Si descargaste y descomprimiste el artefacto en `test-results/performance`, puedes reconstruir la tabla sin levantar servicios.

```sh
python3 scripts/performance/report.py test-results/performance/summary.json
```
