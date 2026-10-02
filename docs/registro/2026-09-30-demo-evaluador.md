# 2026-09-30 · Demo local del evaluador

## Decisión anterior

El evaluador (`ATTEMPT_CLOSED` → `SCORE_CALCULATED` / `SCORE_DEFERRED`) solo se podía ver con
`scripts/probar-bot-evaluador.sh` (OK/FALLO por consola). No había forma visual de dispararlo ni de ver
el resultado: el evaluador no tiene endpoints HTTP propios y el navegador no puede publicar en Kafka.

## Motivo

Hacía falta una demo para probar el evaluador de punta a punta y un lugar donde cada cambio futuro
(persistencia del puntaje, reintento de diferidos, apelaciones, cierre de curso) se pueda ver y probar.

## Regla vigente

- Nuevo perfil `evaluador-demo` en `scripts/up.sh` y `scripts/down.sh` → `compose.evaluador-demo.yaml`:
  nginx en `127.0.0.1:8091` con la página `lab/evaluador-demo/index.html` y la identidad inyectada
  (`lab/evaluador-demo/default.conf.template`), un puente HTTP → Kafka (`lab/evaluador-demo/bridge`, sin
  puerto publicado) y `courses-mock` (`lab/courses/expectations.json`).
- No cambian el backend, los contratos, las migraciones, las dependencias ni la CI. Lo único que se
  modifica de lo existente es `up.sh`, `down.sh` y `README.md` (perfil `evaluador-demo`), la guía del
  laboratorio (sección «Demo del evaluador») y el índice de este registro.
- Cada historia del evaluador suma su escenario y su fila de estado a la página (ver la sección «Demo del
  evaluador» del laboratorio).

## Hallazgos que la demo deja a la vista

- No hay idempotencia por intento: dos `ATTEMPT_CLOSED` del mismo intento con distinto `eventId` generan
  dos puntajes (la rama `origin/feature/tema-07-puntaje-explicado-2` agrega `UNIQUE(attempt_id)`).
- El puntaje no se guarda ni se puede consultar por HTTP en `develop`.
- `SCORE_DEFERRED` se publica, pero ningún proceso vuelve a evaluar.
- La rúbrica del intento sale de la configuración, no de la activa del curso-cohorte.
- El dead-letter es una tabla sin endpoint ni tópico `.DLT`.
- `docs/06-operacion-calidad-y-pruebas/04-estado-de-implementacion/ep-06/` dice que no hay listener,
  outbox ni evaluador: está desfasado (no se corrigió acá).

## Documentos actualizados

`README.md` (perfil `evaluador-demo`), `docs/02-arquitectura-y-plataforma/07-laboratorio-integracion-local.md`
(sección «Demo del evaluador»).

## Evidencia de prueba

- `bash scripts/up.sh local evaluador-demo` y `http://localhost:8091`: «Correr todo» dio 5 de 5. El
  escenario «Evaluador caído» restauró la asignación original y no dejó candidatos. El formulario
  manual publicó un cierre y mostró el `SCORE_CALCULATED` con sus cinco dimensiones. En 375 px no hay
  scroll horizontal.
- Con `llm-service` detenido, el gateway de la demo responde 502 en vez de romperse.
- `bash scripts/probar-bot-evaluador.sh`: todos los casos OK contra el mismo stack.
- Gate del repo: `./mvnw clean compile`, `./mvnw verify` (1257 pruebas unitarias y 141 de integración
  sin fallas, Checkstyle, PMD y cobertura mínima cumplidos) y `./mvnw jacoco:report`, todos en verde.
  `git diff --check` sin avisos.

## Ajustes de la revisión (2026-10-02)

La revisión del PR encontró tres casos en los que la página podía informar un resultado que no era del
evaluador. Se corrigieron en `lab/evaluador-demo/index.html` y `lab/evaluador-demo/bridge/Bridge.java`:

- **Escenarios 2 y 3 ejecutados sueltos.** Comparten el intento base y comparaban contra una cantidad
  fija de puntajes: el 3 dos veces, o el 2 después del 3, marcaban una falla falsa. Ahora cuentan los
  puntajes antes de publicar y comparan contra eso.
- **Lectura cortada del tópico.** El puente corta a los 6 s y devolvía lo leído sin avisar, así que un
  check de ausencia podía pasar sin haber visto todo `llm.events`. `/events` responde ahora
  `{"truncated": false, "events": [...]}` y los escenarios 2, 3 y 4 fallan con «lectura completa de
  llm.events» si quedó incompleta.
- **«Evaluador caído» a medias.** Si la pestaña se cerraba antes de restaurar, el evaluador quedaba
  asignado a `fake-evaluator-invalid` en la base local. La página anota en `localStorage` cómo
  deshacerlo antes de cambiar la asignación y lo restaura al volver a abrirse.

La guía del laboratorio suma los puntos «Lecturas incompletas» y «Si "Evaluador caído" queda a medias».

Evidencia de estos ajustes:

- `git diff --check` sin avisos y `./mvnw clean compile` en verde.
- `Bridge.java` compila con `javac --release 21` contra los jars de Kafka y Jackson del repositorio
  Maven local (no contra los de la imagen `apache/kafka:3.8.0`).
- El script de la página, ejecutado en Node contra un puente y un evaluador simulados: el 3 dos veces
  y el 2 después del 3 pasan; con `truncated: true` el 2 y el 4 fallan por lectura incompleta; el 5
  restaura y borra la marca; con una marca pendiente, la carga restaura la asignación y archiva el
  deployment temporal.
- Gate del repo repetido con estos ajustes: `./mvnw clean verify` dio `BUILD SUCCESS` (1257 pruebas
  unitarias, 3 omitidas, y 141 de integración sin fallas ni errores; Checkstyle con 0 violaciones, PMD
  y el umbral de cobertura cumplidos). `./mvnw jacoco:report`: 95,8 % de instrucciones y 95,7 % de
  líneas en el módulo `app`.
- Demo en vivo con estos ajustes, en un proyecto compose aislado (`compose.yaml` +
  `compose.evaluador-demo.yaml`, base nueva, proveedor fake), `http://localhost:8091`:
  - «Correr todo» dio 5 de 5.
  - El escenario 3 dos veces seguidas y después el 2, ejecutados sueltos: los tres pasan (el intento
    pasó de 2 a 3 y a 4 puntajes; el reenvío del mismo `eventId` lo dejó en 4) y todas las lecturas
    de `llm.events` llegaron completas.
  - «Evaluador caído» interrumpido con una recarga mientras el evaluador tenía asignado
    `fake-evaluator-invalid`: al cargar, la página restauró la asignación original, archivó el
    deployment temporal (no quedaron candidatos), borró la marca y mostró el aviso.
- El escenario 4 suma un séptimo evento inválido, sin `eventVersion`: la página lo listaba entre lo que
  rechaza el listener, pero ningún escenario lo publicaba. En vivo, en otro proyecto compose aislado:
  los 7 publicados, los 7 en `llm.events`, ningún `SCORE_*`, y `llm.event_dead_letter` registró los
  seis rechazos con su motivo (entre ellos «eventVersion ausente o distinto de 1»); el de otro
  `eventType` se ignora sin dead-letter. Con ese cambio, los cinco escenarios volvieron a pasar.
- **No se verificó en vivo:** una respuesta con `truncated: true` (haría falta un tópico que no se lea
  en 6 s); ese camino solo se probó con el puente simulado.

## Ajustes de la auditoría (2026-10-02)

Una auditoría técnica del PR señaló casos en los que la demo podía dar verde sin haber comprobado lo
que decía comprobar. Se corrigió, siempre dentro de `lab/evaluador-demo/`:

- **Checks de ausencia con intento testigo (escenarios 2 y 4).** Esperaban un tiempo fijo (9 s y 12 s)
  y leían una vez: con el evaluador lento o caído pasaban sin haber visto nada. Ahora publican detrás
  un intento válido con la misma clave Kafka y esperan su resultado; si el testigo no llega en 45 s el
  escenario falla. De paso «Correr todo» bajó de alrededor de un minuto a 15 s.
- **Escenario 4 por `eventId`.** Comparaba cantidades; ahora coteja los `eventId` publicados contra
  los leídos. El texto de lo esperado ya no menciona el dead-letter, que la página no puede ver.
- **Restauración de «Evaluador caído».** La marca se anota antes de crear el deployment temporal (con
  el slot) y se completa con su id; hay una marca por ejecución, con versión, pestaña y hora. Al
  recuperar, la asignación original se devuelve solo si el evaluador sigue apuntando al temporal, y
  las marcas recientes de otra pestaña no se tocan.
- **Puente.** `POST /publish` rechaza con 400 un cuerpo con texto después del JSON; `q` exige un UUID
  con forma 8-4-4-4-12; `truncated` también avisa cuando sin filtro se recorta a los últimos 50; y
  los 6 s de `/events` cuentan desde que entra el pedido, incluidas las consultas de metadatos.

No se cambió, con su motivo:

- *Timeout en los `fetch` de la página:* todo pasa por el nginx de la demo, que corta a los 3 s de
  conexión y 10–20 s de lectura y devuelve un error.
- *`/events?q=%ZZ` responde 502:* no se reproduce; el servidor HTTP del JDK rechaza esa URL con 400
  antes de llegar al puente.
- *Enlace roto al contrato en la guía, `compose.workbench.yaml` inexistente, `down.sh` con menos
  perfiles que `up.sh` y `GROQ_API_KEY` sin validar:* son previos a este PR y quedan fuera de alcance.
- *Pulido del puente y de la página* (shutdown hook, `405` por método, imágenes por digest,
  `aria-live`, bloqueo de botones durante «Correr todo», healthcheck de `courses-mock`): quedan como
  mejoras posibles para quien continúe.

Evidencia de estos ajustes:

- `git diff --check` sin avisos; `node --check` sobre el script de la página; `Bridge.java` compila
  con `javac --release 21`.
- Puente ejecutado localmente: cuerpo con basura después del JSON, JSON roto, cuerpo sin `value`, `q`
  de 36 guiones y `q` que no es UUID responden 400; con el broker inalcanzable `/events` responde 502
  a los 6,1 s.
- Demo en vivo, en un proyecto compose aislado con base nueva y proveedor fake:
  - «Correr todo» dio 5 de 5 en 15 s, con el testigo evaluado en 2,3–2,4 s y los 7 `eventId`
    encontrados.
  - Con `llm-service` detenido, los escenarios 2 y 4 fallan con «el evaluador ya procesó lo publicado
    (… no llegó en 45 s: el resultado no es concluyente)» aunque el resto de sus checks pase. Antes
    daban verde.
  - Marca que apunta a un deployment que no es la asignación actual: no se hace el `PUT`, la
    asignación queda intacta y la marca se borra.
  - Marca sin id (solo slot) con el candidato creado: se archiva el candidato; si además estaba
    asignado, se restaura la asignación original.
  - Marca reciente de otra pestaña: no se toca. Marca vieja de otra pestaña, de otra versión o
    ilegible: se limpia sin cambiar la asignación.
  - «Evaluador caído» interrumpido con una recarga: asignación restaurada, sin candidatos ni marcas.
- Gate del repo repetido con estos ajustes: `./mvnw clean verify` dio `BUILD SUCCESS` (1257 pruebas
  unitarias, 3 omitidas, y 141 de integración sin fallas ni errores; Checkstyle con 0 violaciones, PMD
  y el umbral de cobertura cumplidos). `./mvnw jacoco:report`: 95,8 % de instrucciones y 95,7 % de
  líneas en el módulo `app`.
- **No se verificó en vivo:** una respuesta con `truncated: true` ni dos pestañas reales a la vez (el
  caso de otra pestaña se probó escribiendo la marca a mano).
