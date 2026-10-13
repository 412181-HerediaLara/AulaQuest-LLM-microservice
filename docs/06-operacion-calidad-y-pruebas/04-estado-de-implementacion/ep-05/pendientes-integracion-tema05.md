# Integración con Tema 05 · pendientes (2026-09-28)

> **Actualización 2026-10-10 (US #4463).** Las decisiones D, I, K y L de las tablas de abajo ya tienen
> respuesta escrita de Tema 05 (la J no figura en las cartas del evaluador): ver [el registro](../../../registro/2026-10-09-g03-evaluador-us-4463.md) y la
> [propuesta](../../../contracts/equipos/propuesta-attempt-closed-t05-t07.md). Qué hace hoy el listener, con
> evidencia: [estado de la integración](estado-integracion-attempt-closed.md). El contrato vigente es el
> AsyncAPI 8.1.0 de `docs/contracts/` (las menciones de abajo a `llm-service-kafka-contract v13` son del
> 2026-09-28). Lo que sigue en las tablas es el texto original, conservado como historia.

Lo que queda abierto después de dejar el tutor y el evaluador listos para que practice-service (Tema 05) se
conecte por el API Gateway y el broker compartido. **Todavía no están cargados en Taiga**: se documentan acá para
no perderlos. Ninguno bloquea que Tema 05 empiece a integrar contra el bot de prueba.

## Estado de partida

Hecho en la rama `fix/tutor-trusted-service` y desplegado en prod el 2026-09-28:

- `POST /api/llm/tutor/interactions` identifica al alumno por el `learnerId` del cuerpo cuando no llega
  `X-Delegated-User`, que es como llama el Gateway con un token de servicio. El `403` queda solo para un
  delegado inválido o distinto de `learnerId`.
- Los `400` (JSON inválido, cuerpo vacío, falta la `Idempotency-Key` o no es UUID) responden
  `application/problem+json` con `requestId`.
- El servicio confiable del tutor se configura con `LLM_TUTOR_TRUSTEDSERVICE`; en prod es
  `practical-challenge-service`.
- Guía v4 y contratos publicados en el Skill Hub: `building-the-practice-service-tutor-client-and-score-consumer`
  v8, `llm-service-http-contract` v8 y `llm-service-kafka-contract` v13.
- Verificado en prod:
  - tutor dentro de la mesh sin delegado: `200`;
  - JSON inválido: `400` `problem+json`;
  - `ATTEMPT_CLOSED` → `SCORE_CALCULATED` en el broker compartido en unos 2 s, con el mismo `X-Request-Id` y
    trace-id;
  - Eureka `UP`.

## Pendientes

| # | Qué | Dónde iría | Por qué sigue abierto |
|---|---|---|---|
| A | `learnerId` obligatorio en `/tutor/conversations`, comparado con el dueño; si llega `X-Delegated-User`, tiene que coincidir | Tarea de G03 · LLM-EP05-H03 | Esos endpoints siguen exigiendo `X-Delegated-User` (`403` sin él), así que por el Gateway practice-service no puede usarlos. No es un agujero: el control de dueño no se saltea. Cambia el contrato (`learnerId` pasa a obligatorio) |
| B | Que el tutor responda dentro de los 3 s del Gateway | Tarea de la historia del tutor, o US técnica nueva | Hoy espera 8 s por intento con 3 intentos (`llm.tutor.invocation-timeout-ms`, `llm.gateway.resilience.max-attempts`): hasta ~24 s. Con el modelo real el Gateway cortaría con `503`. Bloquea el paso al modelo real. Opciones: timeout de ~2,5 s y un solo intento solo para `TUTOR`, con fallback `unavailable` (corto plazo); asíncrono, con `202` y un `GET` idempotente; o pedirle a plataforma más tiempo para `/api/llm/tutor/**` |
| C | #663: una conversación inexistente (hoy `422`) y una ajena (`403`) tienen que responder igual | Ya existe en H03 | Hoy la diferencia revela si la conversación existe. Cambia los códigos de error del contrato |
| D | Decidir los dos pedidos de Tema 05: `conversationId` en vez de `transcript` en `ATTEMPT_CLOSED`, y el contexto del desafío solo en el primer mensaje | Tarea de decisión; si se aceptan, US nueva | Cambian el contrato de Kafka y llevan migración. A Tema 05 le dijimos que lo estamos evaluando |
| E | Confirmar con Tema 11 el uso de la tabla `event_dead_letter` en lugar de publicar en `llm.events.DLT` | Tarea de coordinación en la historia del evaluador | `contratos-kafka` espera el DLT. Si no lo aceptan, hay que implementar la publicación |
| F | Actualizar [`tutor-como-funciona.md`](tutor-como-funciona.md) | Tarea de H03 | Todavía dice que sin `X-Delegated-User` el tutor responde `403` y que la identidad está "a confirmar" |

## Decisiones abiertas con Tema 05 (2026-10-04)

Ninguna está cerrada con Tema 05. Se anota cómo lo pensamos de este lado (Tema 07) para no depender de los
chats. Lo que se dice de Tema 05 sale de leer su repositorio (`develop` al 2026-10-03) y de lo conversado con
ellos; hay que confirmarlo antes de darlo por acordado. Ninguna cambió todavía el contrato: si alguna lo
cambia, se consulta antes y los campos nuevos van en `snake_case`.

| # | Tema | Cómo está hoy | Cómo lo pensamos de este lado | De quién depende |
|---|---|---|---|---|
| G | Solución esperada (`expectedSolution`) | Es opcional en el contrato. Tema 05 no la manda y en su documentación la lista como dato privado que no comparte. Si llega, se usa solo en memoria: no va al modelo, no se guarda, no se loguea ni se devuelve | Recomendamos que la manden, sobre todo en `low`. Sin ella: en `high` no pasa código, en `medium` pasan hasta 2 líneas y en `low` no se revisa la respuesta. Con ella se corta la solución en cualquier nivel, también con otros nombres o formato (#4395) | Tema 05 |
| H | Qué hacer en `low` sin solución esperada | `low` lo usan en hackathon cronometrado y en revisión de código entre pares, donde hay muchas soluciones válidas. En `low` el guardarraíl de salida no revisa nada | Dejar `low` libre en revisión de código (el tutor necesita citar código) y mandar `medium` en hackathon (ahí el alumno tiene que escribir el programa). Es el nivel que elige Tema 05: no cambia nada de este lado. Alternativa que sí sería un cambio nuestro: un tope de código propio para `low` | Tema 05 y producto (el PRD pone los dos tipos en nivel bajo) |
| I | `conversationId` en vez de `transcript` en `ATTEMPT_CLOSED` (pendiente D) | Tema 05 manda la conversación completa. El evaluador usa esa copia y no lee nuestra base | Por ahora no. La copia de Tema 05 es lo que el alumno vio; la nuestra puede tener respuestas que llegaron después del corte del Gateway. Desde #4414 cada mensaje guarda su intento y su origen, así que técnicamente ya se puede. Si se acepta: lo sigue publicando Tema 05, se aceptan los dos formatos durante la transición y hay que definir qué se manda cuando el alumno no usó el tutor | Tema 07 y Tema 05 |
| J | Contexto del desafío solo al crear la conversación (pendiente D) | Cada pedido manda intento, desafío, curso, alumno y nivel | A favor, sin romper lo actual: si llega el `conversacionId`, el resto pasa a ser opcional. Desde #4391 el pedido tiene que ser del mismo desafío y curso que la conversación | Tema 07 y Tema 05 |
| K | Alumno que no usó el tutor | Tema 05 publica `ATTEMPT_CLOSED` con `transcript` vacío. El evaluador lo puntúa igual: con el bot da una nota arbitraria y con un modelo real el resultado no está definido | Hace falta una regla. Opciones: no llamar al modelo y publicar un resultado fijo; marcar el puntaje como "sin uso del tutor" (campo nuevo, cambio aditivo de contrato); o que Tema 05 no tome nuestra nota en ese caso | Evaluador (Tema 07) y Tema 05 |
| L | Campo `confidence` en `SCORE_CALCULATED` | La documentación de Tema 05 dice que lo reciben y lo conservan (`LOW`, `MEDIUM`, `HIGH`). Nuestro contrato y nuestro código no lo tienen | Aclararlo con ellos: o no lo esperan, o hay que definirlo y agregarlo | Evaluador (Tema 07) y Tema 05 |
| M | Qué ve el alumno cuando el tutor no está disponible (#4401) | Respondemos `200` con `state: unavailable` y un texto fijo. Ese resultado queda guardado bajo la `Idempotency-Key`: repetir el pedido con la misma clave devuelve el mismo aviso. Tema 05 ya usa una clave nueva en cada llamada, no guarda ese intercambio en su transcripción y, si la llamada falla o el Gateway corta a los 3 s, le muestra al alumno un error de tutor no disponible | Proponerles dejarlo así y registrar el acuerdo en la guía: texto actual, y reintento siempre con clave nueva | Tema 05 (falta su confirmación) |
| N | Textos de la guía que quedaron atrás a propósito | La guía dice que el guardarraíl corta si la respuesta "contiene literalmente" la solución, y que el `404` es para una conversación inexistente o de otro alumno | Desde #4395 también corta por estructura de código, y desde #4391 el `404` vale también para otro desafío u otro curso. Tema 05 no tiene que cambiar nada (guardan una conversación por intento). Se actualiza la guía cuando se cierre el punto G con ellos | Tema 07 |
| O | Cortes del clasificador de intención (#4397) | Desde #4397, si el mensaje no es una consulta legítima (pide la solución, intenta saltear las reglas, es de otro tema u ofensivo), el tutor responde un aviso fijo sin llamar al modelo. Para Tema 05 es una respuesta normal: `200` con `state: completed`, igual que los cortes que ya existían. No cambia el contrato ni lo que ellos tienen que hacer | Dejarlo así. Abierto: si Tema 05 necesita distinguir un aviso fijo de una respuesta del tutor (por ejemplo, para no contarlo como ayuda o para mostrarlo distinto), habría que agregar un campo, que sería un cambio aditivo de contrato en snake_case. También les afecta la transcripción: el aviso fijo queda en la copia que mandan al evaluador | Tema 07 y Tema 05 |

Dato de contexto, sin decisión pendiente: Tema 05 ya manda el `riskLevel` según el tipo de desafío (`high` en
completar código y encontrar el bug; `medium` en algoritmos, refactor y modelado; `low` en hackathon y revisión
de código entre pares).

## Cuando Tema 05 empiece a probar

- **Mirar juntos su primera llamada al tutor por el Gateway, con un token real.** Nunca se probó: sin token, el
  Gateway responde `401` antes de rutear, así que no confirma que `llm-service` esté en la allowlist. Cómo leer
  el código:
  - `401`: identidad o scope;
  - `404`: el Gateway no tiene la ruta hacia `llm-service`;
  - `503`: timeout o servicio caído.
- **Confirmarles su primer `ATTEMPT_CLOSED` y el `SCORE_*`.** Si el evento cae en `event_dead_letter`, pasarles el
  motivo registrado.
- **Antes del modelo real:** configurar la asignación y la API key, y calibrar el evaluador. Hoy pone el mismo
  valor en las cinco dimensiones.
