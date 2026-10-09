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

## MinIO del laboratorio (#3966)

`compose.yaml` levanta `minio` (almacenamiento de objetos) y `minio-init`, que corre una vez por `up` y
termina. El init ([`lab/minio/init.sh`](../../lab/minio/init.sh), idempotente) crea el bucket
`courses-material` con versionado, sube el PDF de ejemplo del repo con su SHA-256 como metadata y crea el
usuario de **solo lectura** `llm-service-readonly`. Simula lo que Tema 02 y plataforma pondrían en el
entorno compartido ([propuesta](../contracts/equipos/plataforma-almacenamiento-material-propuesta.md)).
`llm-service` todavía no lo lee (#3969). Credenciales de ejemplo en `.env.example`.

Sin puertos publicados (ADR-015). Para probar la lectura con el usuario de solo lectura:

```bash
docker run --rm --network llm-default --entrypoint sh bitnamilegacy/minio-client:2025.5.21 -c '
  mc alias set ro http://minio:9000 llm-service-readonly llm-service-readonly-secret
  mc ls --recursive ro/courses-material
  mc stat ro/courses-material/templates/aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa/materials/bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb/v1/PRD-Plataforma-Gamificada-TP.pdf'
```

Escribir o borrar con ese usuario responde *Access Denied*. Volver a correr el init
(`docker compose -f compose.yaml run --rm minio-init`) no sube otra versión si el PDF no cambió (compara el
SHA-256 de la metadata).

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

## Moderador con respuestas grabadas (perfil `moderacion-fake`)

Sirve para que chat-service pruebe la conexión real entre microservicios (chat → API Gateway →
`llm-service` desplegado) contra `POST /api/llm/moderation/v1/decisions` **sin gastar cuota de Groq ni
de OpenAI** (el safeguard gratis sostiene ~2 pedidos por minuto). Con el perfil, el moderador contesta
con las **respuestas reales ya grabadas** de los 160 casos del corpus. Todo lo demás es el de
producción: ruteo `PRIORITY`, umbrales de severidad, idempotencia, outbox, auth y headers del Gateway. Ningún adaptador HTTP, compose ni config del servidor cambia.

**Prender** (en el servidor): en el `.env` junto al compose, `SPRING_PROFILES_ACTIVE=default,moderacion-fake`
(si ya hay otro perfil, agregar `,moderacion-fake`) y recrear solo `llm-service`:

```bash
docker compose -f compose.server.yaml up -d
# mesh: el nombre de proyecto importa
docker compose -p llm-service -f compose.mesh.yaml up -d --build
```

**Apagar:** sacar `moderacion-fake` del `.env` y repetir el comando. El perfil se lee **al arrancar**
(no por mensaje), así que recrear el contenedor corta `llm-service` unos segundos para todo lo que
atiende (moderador, tutor, evaluador): avisar a quien esté probando. Chat manda siempre lo mismo; el
interruptor no viaja en el request.

La imagen del servidor (`compose.server.yaml`) tiene que incluir este código: quién la publica y con
qué etiqueta se acuerda aparte. Para confirmar que quedó prendido, `docker compose logs llm-service`
muestra el aviso `PERFIL moderacion-fake ACTIVO` en cada arranque.

| Qué manda chat | Qué contesta el moderador |
| :--- | :--- |
| Un `candidate` idéntico al de un caso de `calibration-set.jsonl` o `golden-set.jsonl` (`app/src/test/resources/moderation/`) | El veredicto real del safeguard, calibrado como en producción (`classifier_used: llama-guard`) |
| Cualquier otro texto | `ALLOW` con severidad `LOW` y `classifier_used: llama-guard`, al instante: nunca `PENDING`, no se encola |
| La misma `idempotency_key` con otro texto | `422`, como siempre: usar una clave distinta por mensaje |

Límites:

- `classifier_used` muestra ids reales (`llama-guard`, `omni-moderation`) aunque la respuesta sea grabada.
- La respuesta es instantánea y con `PRIORITY` siempre decide el safeguard: no se ejercitan el timeout de
  700 ms ni el respaldo a omni.
- **Un mensaje fuera del corpus sale permitido aunque sea un insulto o una amenaza.** El veredicto solo es
  confiable para los 160 casos; no es una medida de calidad del moderador.
- No se puede probar el camino `PENDING` ni `EXPIRED` con este perfil: el fake nunca falla. Ese camino existe
  en el modo real, cuando los proveedores fallan, y el relay de Kafka sigue apagado (`llm.kafka.enabled=false`),
  así que los eventos diferidos no llegan a chat. Lo síncrono sí se prueba de punta a punta.
- Si se recalibra o se cambia el corpus hay que regenerar los archivos (ver el
  [README del corpus](../../app/src/test/resources/moderation/README.md)).
- **Nunca con usuarios reales.**
- Volver a la IA real en ese servidor exige las `LLM_MODERATION_*` (y las keys) en el compose, que hoy
  `compose.server.yaml` y `compose.mesh.yaml` no pasan al contenedor: es un cambio de despliegue a acordar.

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

## Demo del evaluador

Una página para ver al evaluador de llm-service trabajar: cierra un intento, muestra el puntaje (o el
diferido) que publica y deja a la vista lo que todavía falta. Es el lugar donde se prueba a mano cada
cambio del evaluador.

```bash
bash scripts/up.sh local evaluador-demo     # http://localhost:8091
bash scripts/down.sh local evaluador-demo   # para bajarlo
```

```text
Navegador -- /api/llm/** --> evaluador-demo (nginx, identidad inyectada) --> llm-service
          -- /demo/kafka/** -> evaluador-demo --> evaluador-bridge --> kafka-local (tópico llm.events)
llm-service -- /api/courses/** --> courses-mock
```

- **Por qué hay un puente.** El evaluador se dispara por Kafka (`ATTEMPT_CLOSED`) y el navegador no puede
  publicar ahí. `lab/evaluador-demo/bridge/Bridge.java` es un servidor HTTP mínimo que publica lo que la
  página le pide (con los headers `traceparent` y `X-Request-Id` del contrato) y lee `llm.events` para
  mostrar el `SCORE_CALCULATED` o el `SCORE_DEFERRED`. Se compila en su Dockerfile contra los jars de la
  imagen `apache/kafka`, no agrega dependencias al `pom.xml` y no publica puertos al host.
- **Identidad.** Igual que en la demo del tutor: el navegador no manda identidad; nginx la pone según el
  prefijo de ruta (sin prefijo: el servicio de desafíos prácticos; `/demo/admin/`: `admin-service`
  delegando al docente del curso `2222…`). `courses-mock` atiende a llm-service por la red.
- **Proveedor.** Usa el `fake` de `compose.yaml`: no gasta tokens y el puntaje es determinístico.
- **Qué tiene la página.** Cinco escenarios con ✔/✘ (cierre válido, mismo evento repetido, mismo intento
  con otro `eventId`, eventos inválidos, evaluador caído), un formulario para cerrar un intento a mano y
  ver sus eventos, las lecturas de rúbricas, calibración, pendientes y uso del gateway, y la tabla de
  estado y pendientes.
- **El escenario «Mismo intento, eventId nuevo»** documenta un hueco: hoy no hay idempotencia por
  intento y se evalúa dos veces. Cuando se agregue, hay que invertirlo.
- **El dead-letter no se puede mostrar.** `event_dead_letter` es una tabla sin endpoint; la página lo
  dice en vez de inventar uno. Para verlo, `scripts/probar-bot-evaluador.sh`.
- **Lecturas incompletas.** El puente lee `llm.events` desde el principio y corta a los 6 s. Si no llegó
  al final (o dejó mensajes fuera por el tope de cantidad) responde `truncated: true`, y los escenarios
  que comprueban que algo *no* apareció fallan con «lectura completa de llm.events» en vez de pasar sin
  haber visto todo el tópico.
- **Intento testigo.** "No apareció un puntaje" solo prueba algo si el evaluador ya procesó lo publicado.
  Los escenarios 2 y 4 publican detrás un intento válido con la misma clave Kafka (misma partición, mismo
  orden) y esperan su resultado; si el testigo no llega, el escenario falla en vez de pasar por no haber
  visto nada.
- **Si «Evaluador caído» queda a medias.** Ese escenario asigna por un momento el modelo
  `fake-evaluator-invalid` al evaluador. Si se recarga o se cierra la pestaña antes de que termine, la
  asignación queda cambiada en la base local y todo cierre sale `SCORE_DEFERRED`. La página lo anota en
  el navegador antes de crear el deployment temporal y lo deshace sola al volver a abrirla (avisa arriba
  de los escenarios): archiva ese deployment y devuelve la asignación original solo si el evaluador
  sigue apuntando al temporal, para no pisar un cambio hecho después. Desde otro
  navegador hay que reasignar a mano con `PUT /api/llm/model-assignments/evaluator`, o bajar el stack
  con `scripts/down.sh local evaluador-demo -- --volumes`, que borra la base local.

### Cómo sumar un cambio del evaluador a la demo

Cada historia del evaluador lleva una tarea «Reflejar el cambio en la demo del evaluador»:

1. Agregar el escenario a `SCENARIOS` en `lab/evaluador-demo/index.html` (o una lectura a `RELATED`).
2. Sumar o actualizar su fila en `STATUS` (de «Falta» a «Parcial» o «Anda»).
3. Si hay un endpoint nuevo, agregarlo al `location` de `lab/evaluador-demo/default.conf.template` solo si
   necesita una identidad distinta de las dos existentes.
4. Anotar la evidencia en una entrada de [`registro/`](../registro/README.md).
