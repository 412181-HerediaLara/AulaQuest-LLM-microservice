# Laboratorio de integración local

Este entorno prueba contratos reales de `llm-service` sin exigir todavía el Gateway, Courses ni el
frontend oficiales. Es la única variante mantenida: la variante empaquetada que existía en
`demo/` se unificó acá (ver [`registro/`](../registro/README.md) por la fecha de la fusión) —
`gateway-mock` y `courses-mock` comparten exactamente la misma configuración, en
[`lab/gateway/nginx.conf`](../../lab/gateway/nginx.conf) y
[`lab/courses/expectations.json`](../../lab/courses/expectations.json).

```text
Workbench Angular -- /api/** --> gateway-mock -- /api/llm/** --> llm-service --> PostgreSQL
                                             \-- /api/courses/** --> courses-mock
```

## Qué es real y qué se simula

- **Real:** controllers, autorización funcional, casos de uso, JDBC, Flyway, PostgreSQL, adaptadores
  HTTP de `llm-service`, contratos OpenAPI y el broker Kafka local (`kafka-local`, ver
  `compose.yaml`) — `llm-service` depende de él para arrancar sano, aunque no sea el bus real de la
  plataforma (`event-bus`).
- **Simulado por red:** autenticación/borde del Gateway y `courses-service` (MockServer).
- **Fuera del laboratorio:** frontend oficial, IdP, Eureka y proveedores LLM con credenciales de
  producción.

Antes de la primera vez, crear la red externa que usa `compose.yaml` para integrarse con la
plataforma (solo hace falta una vez por máquina):

```bash
docker network create tpi-platform
```

Desde `llm-service/`:

```bash
docker compose -f compose.yaml -f compose.workbench.yaml up --build
```

Abrir `http://localhost:4200/docente`. El navegador sólo usa rutas relativas; nunca conoce hosts
internos, tokens M2M ni headers de identidad. Para detenerlo:

```bash
docker compose -f compose.yaml -f compose.workbench.yaml down
```

El Gateway mock descarta la identidad enviada por el navegador, agrega identidad delegada,
`traceparent` y `X-Request-Id`, y conserva el path completo. `llm-service` consulta membresías
mediante su cliente HTTP real usando un Bearer M2M; los casos de Cursos están en
[`lab/courses/expectations.json`](../../lab/courses/expectations.json).

El Workbench no es el frontend final. Sirve como consumidor plug-and-play de referencia para el
equipo Angular: las rutas, esquemas, paginación, idempotencia, `If-Match`, SSE y Problem Details se
obtienen exclusivamente de [`../../contracts/llm-service.openapi.yaml`](../contracts/llm-service.openapi.yaml).

## Escenarios de prueba (UUIDs mágicos)

Para probar cómo reacciona la interfaz y el backend a distintas respuestas del servicio de cursos
(fallas, permisos insuficientes o demoras), `courses-mock` responde según el UUID del curso.
Navegá a `http://localhost:4200/courses/<UUID>` con el UUID correspondiente:

| UUID del curso | Rol simulado | Escenario | Código HTTP del mock |
| :--- | :--- | :--- | :--- |
| `22222222-2222-2222-2222-222222222222` | **TEACHER** | Flujo exitoso (camino feliz) | `200 OK` |
| `33333333-3333-3333-3333-333333333333` | **STUDENT** | Acceso denegado (solo docentes) | `200 OK` del mock, `403` lo decide `llm-service` por rol |
| `44444444-4444-4444-4444-444444444444` | *N/A* | Curso inexistente | `404 Not Found` |
| `55555555-5555-5555-5555-555555555555` | *N/A* | Falla interna en el servicio de cursos | `500 Internal Server Error` |
| `66666666-6666-6666-6666-666666666666` | *N/A* | Latencia extrema (demora 5 s) | `200 OK` con `delay` de 5 s |

> **Nota:** la identidad de desarrollo vive en el Gateway mock, no en el workbench ni en
> `llm-service`. Cambiarla debe hacerse como un escenario explícito de gateway, nunca enviando
> headers desde el navegador.

## Demo del tutor

Página única para presentar el tutor socrático (`POST /api/llm/tutor/interactions`, el contrato con
Tema 05): explica el pipeline y sus niveles de seguridad, ejecuta en vivo cada escenario contra el
`llm-service` local y resume qué anda y qué falta.

```bash
bash scripts/up.sh local tutor-demo
```

Abrir `http://localhost:8090`. No necesita el frontend Angular ni los mocks del workbench.

| Pieza | Archivo | Rol |
| :--- | :--- | :--- |
| Página | [`lab/tutor-demo/index.html`](../../lab/tutor-demo/index.html) | HTML estático sin build: pipeline, niveles de seguridad, escenarios con ✔/✘, chat libre, telemetría y estado |
| Gateway de la demo | [`lab/tutor-demo/default.conf.template`](../../lab/tutor-demo/default.conf.template) | nginx que sirve la página y reenvía `/api/llm/**` a `llm-service:8086` sobrescribiendo siempre la identidad |
| Compose | [`compose.tutor-demo.yaml`](../../compose.tutor-demo.yaml) | Servicio `tutor-demo` en el puerto 8090; `llm-service` sigue sin publicar puertos |

El navegador nunca manda identidad: cada identidad es un prefijo de ruta que el gateway de la demo
traduce a headers, igual que el API Gateway real.

| Prefijo | Identidad que inyecta | Se usa para |
| :--- | :--- | :--- |
| `/api/llm/` | servicio confiable del tutor (`LLM_TUTOR_TRUSTEDSERVICE`, por defecto `practical-challenge-service`) + `llm.tutor.interact`, sin delegado | Todas las interacciones del tutor |
| `/demo/admin/api/llm/` | `admin-service` + `llm.golden-set.manage` + delegado docente | Telemetría y el escenario de modelo caído |
| `/demo/servicio-no-confiable/api/llm/` | `courses-service` | Escenario 401 |
| `/demo/scope-incorrecto/api/llm/` | servicio confiable con `otro.scope` | Escenario 401 |
| `/demo/delegado-otro/api/llm/` | servicio confiable delegando a otro alumno | Escenario 403 |
| `/demo/delegado-alumno/api/llm/` | servicio confiable delegando al alumno de la demo | Leer el historial de la conversación |

Con el proveedor `fake` (el de `compose.yaml`) las respuestas son determinísticas y no se gastan
tokens. El escenario «Modelo caído» asigna por un momento al tutor el deployment fake
`fake-tutor-invalid` (en un slot de candidato libre), pregunta, restaura la asignación original y
archiva ese deployment. Si no hay slot libre, no toca nada y lo informa.
