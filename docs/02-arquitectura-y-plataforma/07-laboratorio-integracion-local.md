# Laboratorio de integración local

Este entorno prueba contratos reales de `llm-service` sin exigir todavía el Gateway, Courses ni el
frontend oficiales. Es la única variante mantenida: la variante empaquetada que existía en
`demo/` se unificó acá (ver [`registro/`](../registro/README.md) por la fecha de la fusión) —
`gateway-mock` y `courses-mock` comparten exactamente la misma configuración, en
[`labs/infra/gateway/nginx.conf`](../../labs/infra/gateway/nginx.conf) y
[`labs/infra/courses/expectations.json`](../../labs/infra/courses/expectations.json).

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
[`labs/infra/courses/expectations.json`](../../labs/infra/courses/expectations.json).

El Workbench no es el frontend final. Sirve como consumidor plug-and-play de referencia para el
equipo Angular: las rutas, esquemas, paginación, idempotencia, `If-Match`, SSE y Problem Details se
obtienen exclusivamente de [`../../contracts/llm-service.openapi.yaml`](../contracts/llm-service.openapi.yaml).

## Garage del laboratorio (#7446)

`compose.yaml` levanta `garage` con `dxflrs/garage:v2.3.0` como nodo único. Arranca con
`--single-node --default-bucket`; el bootstrap oficial crea el bucket fijo `course-materials` y las credenciales S3 a
partir de `GARAGE_DEFAULT_*`. El API S3 escucha sólo dentro de Docker en `garage:3900`, con región
`garage`; no hay puertos publicados al host. El runtime de `llm-service` todavía no usa este servicio.

El compose tiene defaults públicos e inseguros para que cualquier comando funcione sin `.env`. Para aislar
un laboratorio persistente, copiar `.env.example` a `.env` y generar una vez `GARAGE_RPC_SECRET` junto
con una access key y secret key de laboratorio. No se versionan ni se reemplazan mientras exista el
volumen `llm-garage-data`: allí quedan los metadatos del nodo, bucket, claves y objetos. Si se requiere
un laboratorio nuevo, bajar el stack con `--volumes` y generar los tres valores otra vez.

El healthcheck ejecuta directamente `/garage status`; la imagen v2.3.0 no contiene shell ni `curl`.
Para comprobar S3 desde un contenedor CLI en la red `llm-default`, exportar primero las credenciales
locales de `.env` como variables AWS:

```bash
set -a; . ./.env; set +a
docker run --rm --network llm-default \
  -e AWS_ACCESS_KEY_ID="$GARAGE_DEFAULT_ACCESS_KEY" \
  -e AWS_SECRET_ACCESS_KEY="$GARAGE_DEFAULT_SECRET_KEY" \
  -e AWS_DEFAULT_REGION="$S3_REGION" amazon/aws-cli:2.37.12 \
  --endpoint-url http://garage:3900 s3api head-bucket --bucket course-materials
```

El PDF semilla y la cuenta de solo lectura anteriores se retiraron deliberadamente: no tenían consumidor
activo en tests, scripts ni runtime y no son un requisito de #7446. La carga/descarga real de objetos se
verifica con credenciales de bootstrap; los escenarios de integración de ingesta quedan en #7614.

### Suite aislada Garage/Testcontainers (#7614)

`ObjectStorageGarageIT` no usa el servicio `garage` de Compose: inicia su propio
`dxflrs/garage:v2.3.0` efímero mediante Testcontainers, con volumen de datos descartable, bucket
`course-materials`, región `garage`, credenciales exclusivamente de prueba y un puerto S3 dinámico.
Por eso requiere un Docker Engine disponible, pero no levantar el laboratorio ni publicar puertos fijos.

La suite sube un PDF de fixture, genera una URL GET prefirmada con AWS SDK v2 y comprueba tanto la
descarga S3 directa como la realizada por `PresignedObjectDownloadAdapter`. La URL se firma y consume
sin alterar host, puerto ni query; la allowlist del test admite exactamente el `host:puerto` dinámico del
contenedor. También cubre key inexistente (`404`), límite de bytes (`413`) y rechazo previo por allowlist.

Desde la raíz del repositorio, ejecutar sólo esta integración con:

```bash
./mvnw -pl app test-compile failsafe:integration-test failsafe:verify \
  -Dit.test=ObjectStorageGarageIT
```

En CI forma parte de `./mvnw verify` cuando Docker está disponible. Las credenciales, objetos y puertos
de esta suite no son configuración del runtime ni sustituyen el Garage persistente del laboratorio.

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
| `77777777-7777-7777-7777-777777777777` | **PROFESSOR** | Docente real de Cursos: lectura y escritura | `200 OK` |
| `88888888-8888-8888-8888-888888888888` | **PROFESSOR_READ_ONLY** | Docente real de Cursos: solo lectura (mutaciones `403`) | `200 OK` |
| `aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa` | **GESTOR** | Gestor académico: lectura y escritura | `200 OK` |

> **Nota:** la identidad de desarrollo vive en el Gateway mock, no en el workbench ni en
> `llm-service`. Cambiarla debe hacerse como un escenario explícito de gateway, nunca enviando
> headers desde el navegador.

## Moderador con respuestas grabadas (perfil `moderacion-fake`)

Sirve para que chat-service pruebe la conexión real entre microservicios (chat → API Gateway →
`llm-service` desplegado) contra `POST /api/llm/moderation/v1/decisions` **sin gastar cuota de Groq ni
de OpenAI** (el safeguard gratis sostiene ~2 pedidos por minuto). Con el perfil, el moderador contesta
con las **respuestas reales ya grabadas** de los 160 casos del corpus. Todo lo demás es el de
producción: ruteo `PRIORITY`, umbrales de severidad, idempotencia, outbox, auth y headers del Gateway. Ningún adaptador HTTP ni config del servicio cambia.

**Prender** (en el servidor compartido): `compose.server.yaml` fija `SPRING_PROFILES_ACTIVE=prod` y
ya no lo lee del `.env`; el perfil se agrega con el overlay versionado, que sólo suma
`moderacion-fake` y no habilita `dev`/`test`:

```bash
docker compose -f compose.server.yaml -f compose.server.moderacion-fake.yaml up -d --no-deps llm-service
```

En el laboratorio local (`compose.yaml` o `compose.mesh.yaml`) se sigue usando
`SPRING_PROFILES_ACTIVE` desde el `.env`; el mesh es laboratorio, no el compose del servidor
compartido.

**Apagar:** recrear `llm-service` sin el overlay, para volver a `prod`:

```bash
docker compose -f compose.server.yaml up -d --no-deps llm-service
```

El perfil se lee **al arrancar**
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
| Página | [`labs/html/tutor-demo/index.html`](../../labs/html/tutor-demo/index.html) | HTML estático sin build: pipeline, niveles de seguridad, escenarios con ✔/✘, chat libre, telemetría y estado |
| Gateway de la demo | [`labs/html/tutor-demo/default.conf.template`](../../labs/html/tutor-demo/default.conf.template) | nginx que sirve la página y reenvía `/api/llm/**` a `llm-service:8086` sobrescribiendo siempre la identidad |
| Compose | [`compose.tutor-demo.yaml`](../../compose.tutor-demo.yaml) | Servicio `tutor-demo` en el puerto 8090; `llm-service` sigue sin publicar puertos |

El navegador nunca manda identidad: cada identidad es un prefijo de ruta que el gateway de la demo
traduce a headers, igual que el API Gateway real.

| Prefijo | Identidad que inyecta | Se usa para |
| :--- | :--- | :--- |
| `/api/llm/` | servicio confiable del tutor (`LLM_TUTOR_TRUSTEDSERVICE`, por defecto `practical-challenge-service`) + `llm.tutor.interact`, sin delegado | Todas las interacciones del tutor |
| `/demo/admin/api/llm/` | `backoffice-service` + `llm.golden-set.manage` y `llm.model-assignment.manage` + delegado | Telemetría, asignación de modelos y el escenario de modelo caído |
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
  publicar ahí. `labs/html/evaluador-demo/bridge/Bridge.java` es un servidor HTTP mínimo que publica lo que la
  página le pide (con los headers `traceparent` y `X-Request-Id` del contrato) y lee `llm.events` para
  mostrar el `SCORE_CALCULATED` o el `SCORE_DEFERRED`. Se compila en su Dockerfile contra los jars de la
  imagen `apache/kafka`, no agrega dependencias al `pom.xml` y no publica puertos al host.
- **Identidad.** Igual que en la demo del tutor: el navegador no manda identidad; nginx la pone según el
  prefijo de ruta (sin prefijo: el servicio de desafíos prácticos; `/demo/admin/`: `admin-service`
  delegando al docente del curso `2222…`). `courses-mock` atiende a llm-service por la red.
- **Proveedor.** Usa el `fake` de `compose.yaml`: no gasta tokens y el puntaje es determinístico.
- **Versión Angular (US #7084).** `labs/angular/evaluador-interfaz` reproduce estos mismos flujos con componentes
  standalone de `@2026-p4-fe/ui`. Con el perfil arriba, `npm start` en esa carpeta la sirve en `http://localhost:4200`
  con proxy al Gateway de la demo (`:8091`). Su [ficha de uso](../../labs/angular/evaluador-interfaz/README.md) documenta
  cada componente. Mientras conviven, la página de `:8091` sigue siendo la referencia.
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

1. Agregar el escenario a `SCENARIOS` en `labs/html/evaluador-demo/index.html` (o una lectura a `RELATED`) y, mientras
   conviven, también en `labs/angular/evaluador-interfaz` (`scenarios/demo-content.ts` y `ScenarioRunnerService`).
2. Sumar o actualizar su fila en `STATUS` (de «Falta» a «Parcial» o «Anda»).
3. Si hay un endpoint nuevo, agregarlo al `location` de `labs/html/evaluador-demo/default.conf.template` solo si
   necesita una identidad distinta de las dos existentes.
4. Anotar la evidencia en una entrada de [`registro/`](../registro/README.md).

## Demo del consumo y costo de IA

Una página para recorrer las pantallas de consumo de IA contra el `llm-service` real y con datos
sintéticos sembrados: resumen, proveedores, dominios, evolución y usuarios (ADMIN) y el reparto de
dinero del profesor. Sirve para validar contrato, cifras y diseño antes de la versión Angular.

```bash
bash scripts/up.sh local consumo-ia-demo     # http://localhost:8093
bash scripts/down.sh local consumo-ia-demo   # agrega -- --volumes para volver a sembrar de cero
```

El primer arranque construye `llm-service` (varios minutos); los siguientes tardan entre uno y un minuto y medio.
`llm-service` sigue sin publicar puertos: solo se llega por el borde de la demo, que escucha en loopback.

| Pieza | Archivo | Rol |
| :--- | :--- | :--- |
| Página | [`labs/html/consumo-ia-demo/index.html`](../../labs/html/consumo-ia-demo/index.html) | HTML estático sin build: seis vistas con estados cargando, vacío y error (con Reintentar) |
| Borde | [`labs/html/consumo-ia-demo/default.conf.template`](../../labs/html/consumo-ia-demo/default.conf.template) | nginx que sirve la página y reenvía `/api/llm/**` sobrescribiendo siempre la identidad |
| Compose | [`compose.consumo-ia-demo.yaml`](../../compose.consumo-ia-demo.yaml) | `consumo-ia-demo` (puerto 8093), `consumo-ia-seed` (psql de un solo uso) y `courses-mock` |
| Sembrado | [`labs/html/consumo-ia-demo/seed.sql`](../../labs/html/consumo-ia-demo/seed.sql) | Solo `INSERT` en las tablas V82, V88 y V91; no es una migración e idempotente |
| Padrón | [`labs/html/consumo-ia-demo/roster.json`](../../labs/html/consumo-ia-demo/roster.json) | Nombres, legajos y correos sintéticos que simulan el padrón de Tema 02 |
| Mock de Courses | [`labs/html/consumo-ia-demo/courses-expectations.json`](../../labs/html/consumo-ia-demo/courses-expectations.json) | Docente y alumnos de las dos comisiones para validar la membresía |

El navegador nunca manda identidad: cada identidad es un prefijo de ruta que el borde traduce a headers,
con el servicio confiable de la API administrativa (`backoffice-service`) y el scope `llm.golden-set.manage`.

| Prefijo | Identidad que inyecta | Se usa para |
| :--- | :--- | :--- |
| `/api/llm/` | `X-User-Roles: ADMIN` | Las vistas de administración |
| `/demo/sin-admin/api/llm/` | `X-User-Roles: PROFESSOR` | Ver el 403 de las vistas de administración (selector «Identidad») |
| `/demo/profesor/api/llm/` | docente de la comisión A, sin rol ADMIN | La vista del profesor |

**Qué siembra.** Tres meses de consumo (el actual y los dos anteriores) con todos los dominios, dos
proveedores, errores y latencias; la comisión A (con IA), la B (sin IA) y consumo sin curso; fondos de dos
proveedores; la bolsa de la comisión A y el reparto del profesor a ocho alumnos. Los tres alumnos García y
uno más quedan sin asignación para repartir desde cero.

**Cifra de control.** El sembrado termina con un `NOTICE` con el costo del mes en curso que ve el ADMIN por
defecto: **5,0225 USD en 166 llamadas**. Debe coincidir con el «Costo del mes» del Resumen; la «Suma de la serie»
de Evolución puede diferir en el último decimal porque el servicio redondea cada punto. Con «Incluir cursos sin IA»
el Resumen sube a 6,2868 USD (206 llamadas).

**Cómo se prueba cada caso.** El 403: elegir «Sin rol ADMIN». El servicio caído: `docker stop llm-service`
y recargar la vista (aparece el error con Reintentar). El 409 de bolsa y el 422 de mínimo: asignar al
profesor un monto excesivo o menor a lo consumido. El 409 de idempotencia: marcar «Reusar la Idempotency-Key
anterior» y repetir una carga con otro monto. El 422 de rango: poner un «Desde» de más de 12 meses atrás.

Evidencia del recorrido: [registro](../registro/2026-10-10-recorrido-demo-consumo-ia.md).
