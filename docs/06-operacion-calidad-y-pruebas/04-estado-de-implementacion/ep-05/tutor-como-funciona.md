# Tutor socrático — cómo funciona hoy, capas de seguridad y responsabilidades

- **Servicio:** `llm-service` (Tema 07). Estado verificado contra el código al 2026-09-27.
- **Para qué sirve este documento:** es la descripción única y vigente del tutor. Los detalles de
  cada endpoint siguen en [`interactions.md`](interactions.md) y
  [`conversations.md`](conversations.md). El diseño de las capas de seguridad (el "por qué") está en
  [`01-seguridad-y-guardarrailes.md`](../../../04-seguridad-datos-y-cumplimiento/01-seguridad-y-guardarrailes.md).
  Este documento dice **qué está implementado y cómo**.
- **Contrato para Tema 05:**
  [`llm-service-contrato-para-desafios-practicos.md`](../../../contracts/equipos/llm-service-contrato-para-desafios-practicos.md).
  Contrato ejecutable: [`llm-service.openapi.yaml`](../../../contracts/llm-service.openapi.yaml).

---

## 1. Qué es el tutor

Un endpoint, `POST /api/llm/tutor/interactions`, que recibe la pregunta de un alumno durante un
desafío práctico y devuelve una respuesta socrática: una pista o pregunta guía, nunca la solución.
Lo llama `practice-service` (Tema 05) por el API Gateway, en nombre del alumno.

La respuesta sale completa, de una sola vez (sin streaming), porque no se puede mostrar un texto
que todavía no pasó el guardarraíl de salida.

Alrededor del tutor hay endpoints de conversaciones (`/api/llm/tutor/conversations`) para crear,
listar, leer el historial y agregar mensajes del alumno. Ver la sección 5.

## 2. Qué pasa con cada pedido

```mermaid
flowchart TD
    A["POST /tutor/interactions<br/>(practice-service vía Gateway)"] --> B{"¿Servicio confiable,<br/>scope y coherencia de alumno?"}
    B -- no --> B1["401 / 403"]
    B -- sí --> C{"¿Campos válidos?"}
    C -- no --> C1["422"]
    C -- sí --> V{"¿Viene conversacionId?"}
    V -- "sí, inexistente o de otro alumno" --> V1["404"]
    V -- "sí, cerrada" --> V2["409"]
    V -- "sí, propia y abierta / no viene" --> D{"¿Idempotency-Key<br/>ya usada?"}
    D -- "sí, mismo cuerpo" --> D1["Devuelve la respuesta guardada<br/>(no llama al modelo ni audita)"]
    D -- "sí, otro cuerpo" --> D2["422"]
    D -- no --> G{"Capa 1<br/>¿mensaje sospechoso?"}
    G -- sí --> G1["Aviso fijo, sin llamar al modelo.<br/>Usa o crea la conversación y guarda los dos<br/>mensajes como guardrail_input<br/>(fuera del historial y del tope por desafío)"]
    G -- no --> Q{"¿Queda cuota diaria<br/>y tope del desafío?"}
    Q -- no --> Q1["429<br/>(no crea conversación)"]
    Q -- sí --> E["Usa la conversación<br/>o crea una nueva"]
    E --> C4{"Capa 4<br/>¿intención legítima?"}
    C4 -- "no" --> G1
    C4 -- "sí, o no se pudo clasificar" --> F["Carga los últimos 4 mensajes<br/>y guarda el mensaje del alumno"]
    F --> H["Capa 2: arma el prompt<br/>con marcadores"]
    H --> I["Modelo vía AI Gateway<br/>(presupuesto, candidatos, breaker)"]
    I -- falla --> I1["state: unavailable"]
    I -- ok --> J{"Capa 6<br/>¿fuga?"}
    J -- sí --> J1["Redirección socrática fija"]
    J -- no --> K["Respuesta del modelo"]
    I1 --> L["Guarda la respuesta del tutor"]
    J1 --> L
    K --> L
    G1 --> M["Auditoría + cierra la Idempotency-Key"]
    L --> M
```

1. **Autorización** (`TutorGatewayAuthorization` → `GatewayIdentitySupport`). El Gateway valida el
   token y agrega la identidad del servicio y sus scopes. El tutor exige que el servicio sea
   `practical-challenge-service` con el scope `llm.tutor.interact` (si no, 401). Con token de servicio
   sin delegado, el alumno se toma de `learnerId` del cuerpo. Si llega `X-Delegated-User` y difiere
   de `learnerId`, responde 403. Corre antes que todo lo demás.
2. **Validación** (`TutorInteractionController`). Obligatorios: `attemptId`, `challengeId`,
   `courseCohortId`, `learnerId`, `message` (no vacío) y `riskLevel` (`high`, `medium` o `low`).
   Si falta algo: 422 en Problem Details (400 si el JSON está roto o falta Idempotency-Key).
3. **Controles de la conversación, antes de la idempotencia.** Si viene `conversacionId`, debe existir
   y pertenecer al mismo alumno, y ser del mismo desafío y curso que el pedido (si no existe, es de
   otro alumno o es de otro `challengeId`/`courseCohortId`, responde el mismo 404 ProblemDetail,
   para prevenir ataques de enumeración y no mezclar historiales; tarea #4391) y estar abierta (si
   no, 409). Una conversación que no tiene cargado el desafío o el curso no restringe el pedido,
   igual que una sin alumno. Estos controles van
   **antes** de reservar la `Idempotency-Key`: si fallaran después, la clave quedaría reservada sin
   respuesta y todo reintento daría 409 "la solicitud original sigue en curso" (bug corregido el 2026-09-27).
4. **Idempotencia.** Cada pedido lleva `Idempotency-Key`. Repetirla con el mismo cuerpo devuelve la
   respuesta guardada sin volver a llamar al modelo; con otro cuerpo, 422. `expectedSolution` y la
   cabecera `Accept-Language` no entran en la huella de comparación (repetir la misma clave con otro
   `Accept-Language` devuelve la respuesta ya guardada).
5. **Guardarraíl de entrada (Capa 1).** Es lo primero que corre después de la idempotencia. Si el
   mensaje es sospechoso, responde un mensaje fijo localizado según `Accept-Language` (`"es"` o
   `"en"`, `InputGuard.safeRedirect(language)`) y no invoca al modelo. Se usa la conversación
   existente o se crea una, y se guardan los dos mensajes (el del alumno y el aviso) con origen
   `guardrail_input`: no entran al historial del prompt ni cuentan para el tope por desafío. La
   interacción queda auditada. No consume cuota diaria.
6. **Control de cuota diaria y tope por desafío (RF-IA-22 / D-8 / Task #4384-#4387).** Si el mensaje
   pasó la Capa 1, antes de invocar a ningún modelo se verifican dos barreras de volumen:
   - **Tope por desafío:** máximo de 15 consultas por desafío por alumno. Si se supera, responde `429`
     con ProblemDetail indicando el tope del ejercicio alcanzado, sin cabecera `Retry-After` (es un límite acumulativo del ejercicio, no expira a medianoche), sin llamar al modelo ni crear conversación vacía.
   - **Cuota diaria por alumno:** administrada en memoria por `QuotaRegistry` con un límite diario de
     60 consultas (configurable vía `llm.tutor.daily-quota`). Si se agota, responde `429 Too Many Requests`
     con cabecera `Retry-After` (segundos restantes hasta la medianoche UTC) y ProblemDetail
     `urn:tpi:llm:problem:quota-exceeded`, sin gastar presupuesto ni invocar a la IA.
7. **Conversación y clasificador de intención (Capa 4).** Pasada la cuota, si no vino
   `conversacionId` se crea una conversación nueva transparente; si vino, se usa la existente.
   Después corre el clasificador: si el mensaje no es legítimo, responde un aviso fijo y no invoca al
   modelo del tutor. Igual que en la Capa 1, los dos mensajes se guardan con origen
   `guardrail_input`, fuera del historial y del tope por desafío; la cuota diaria ya se consumió
   (ver «Capa 4» más abajo).
8. **Historial, mensaje del alumno y armado del prompt (Capa 2).** Recién ahora se cargan los
   últimos 4 mensajes (2 turnos) como contexto y se guarda el mensaje del alumno. La instrucción del
   sistema va en un mensaje aparte; la pregunta, el historial y el idioma de la plataforma (`{idioma}`,
   como desempate ante consultas solo de código o ambiguas) van en el prompt de usuario con sus marcadores.
9. **Invocación del modelo** (`ModelInvocationService` → AI Gateway). El Gateway aplica un
   presupuesto diario por función y un circuit breaker por proveedor. El tutor tiene un plazo único
   de 2,5 segundos para toda la operación (`llm.tutor.invocation-timeout-ms`), por debajo de los 3
   segundos del API Gateway. Dentro de ese plazo recorre una cadena de hasta 3 modelos candidatos
   (el principal y sus respaldos) con hasta 3 intentos en total (`llm.gateway.tutor.*`); no repite
   el mismo candidato. Lo que tardó el clasificador de intención ya está descontado. La respuesta
   tiene que ser
   prosa de hasta 4.000 caracteres (`ModelResponseSchema`), y el prompt pide 120 palabras como
   máximo.
10. **Si el modelo no puede responder** (timeout, respuesta inválida, proveedor caído o con el
    breaker abierto, presupuesto agotado, función sin modelo): 200 con `state: unavailable` y un
    aviso fijo localizado según `Accept-Language` (`TutorInteractionService.unavailableMessage(language)`).
    Nunca un error HTTP, así la `Idempotency-Key` queda cerrada.
11. **Guardarraíl de salida (Capa 6).** Si detecta fuga, reemplaza la respuesta por una redirección
    socrática fija y el `state` sigue en `completed`. El alumno nunca ve el texto original.
12. **Cierre.** Guarda la respuesta del tutor con sus metadatos de auditoría (`attempt_id`, `trace_id`,
    `origen`, `modelo`, `prompt_version`, `latencia_ms`, `motivo_incidente`), registra una fila en
    `audit_events` (acción `tutor.interaction`) con `riskLevel`, `state`, `guardTriggered` y, si saltó un
    guardarraíl, `guard` (`input_suspicious`, `output_solution`, `output_code` u `output_code_hidden`), y
    completa la `Idempotency-Key`.
13. **Métricas.** Suma una consulta en `llm.tutor.interactions` (con `outcome`: `answered`, `blocked`,
    `unavailable` o `rate_limited`) y, si saltó un guardarraíl, un corte en `llm.tutor.guardrails` (ver
    «Métricas» más abajo). Una repetición por la misma `Idempotency-Key` no se vuelve a contar.

### Idioma de plataforma, mimetismo lingüístico y síntesis cross-lingual

Desde el contrato 3.19.0, `POST /tutor/interactions` acepta la cabecera HTTP opcional `Accept-Language`:

- **Normalización segura (`TutorInteractionController.normalizeLanguage`):** se acota la lectura a los primeros 256 caracteres, se toma el primer rango antes de `,` o `;` (descartando ponderaciones `q=...`) y se normaliza en minúsculas (`Locale.ROOT`). Si es `"en"` o empieza con `"en-"` / `"en_"`, se resuelve `"en"`; cualquier otro valor (ausente, vacío, solo delimitadores como `,` o `;;`, `*` u otros idiomas como `fr-FR`) cae por defecto a `"es"`.
- **Reglas de precedencia en el prompt (`prompts/tutor/system-v1.txt`, `system-v2.txt`, `user-v1.txt`, `user-v2.txt`):**
  1. **Mimetismo lingüístico:** el tutor responde siempre en el idioma natural en que el alumno escribe su consulta (si pregunta en inglés en una plataforma en español, responde en inglés, y viceversa).
  2. **Idioma de la plataforma como desempate (`{idioma}`):** si el mensaje del alumno contiene únicamente código, símbolos o texto ambiguo insuficiente para deducir el idioma, el tutor utiliza el idioma normalizado de `Accept-Language`.
  3. **Síntesis cross-lingual:** cuando la Capa 3 inyecta fragmentos en `<material_curso>` en un idioma distinto al de la consulta del alumno, el tutor sintetiza y explica los conceptos en el idioma de la consulta, preservando sin traducir nombres de clases, métodos, variables, palabras clave y firmas de código (ver [el registro de síntesis cross-lingual](../../../registro/2026-10-15-tutor-sintesis-cross-lingual.md)).
- **Idioma de los avisos fijos por capa:**
  - **Todas las capas defensivas (Capa 1, Capa 4, Capa 6 y contingencia):** responden en **un único idioma** según el idioma resuelto de la interacción (`Accept-Language`, con fallback en `"es"`).
  - **Capa 1 (`InputGuard.safeRedirect(language)`) y contingencia (`unavailableMessage(language)`):** devuelven el aviso directamente en el idioma del turno.
  - **Capa 4 (`TutorIntent.notice(language)`) y Capa 6 (`OutputAntiLeakGuard.safeReplacement(language)` y `hiddenCode(language)`):** resuelven sus textos y marcadores en el idioma del turno, revirtiendo la concatenación bilingüe previa (`es / en`) para evitar respuestas mezcladas y reducir el ruido cognitivo del estudiante (ver [registro de guardarraíles en idioma único](../../../registro/2026-10-20-tutor-guardarrailes-idioma-unico.md)).

### Origen y motivo en la respuesta

Desde el contrato 3.9.0 la respuesta de `POST /tutor/interactions` dice de dónde salió el texto y,
si hubo una intervención o una caída, por qué. Son los mismos valores que se guardan con el
mensaje del tutor (`origen` y `motivo_incidente`), acordados con Tema 05 para su US #6405.

| Situación | `origin` | `incident_reason` |
|---|---|---|
| Respuesta del modelo sin intervención | `model` | ausente |
| Se ocultó solo el código y quedó la explicación | `model` | `codigo_oculto` |
| Mensaje cortado por la Capa 1 | `guardrail_input` | `jailbreak` |
| Mensaje cortado por la Capa 4 | `guardrail_input` | `intent_asks_solution`, `intent_manipulation`, `intent_off_topic` o `intent_offensive` |
| Respuesta reemplazada por tener forma de código | `guardrail_output` | `codigo_reemplazado` |
| Respuesta reemplazada por coincidir con la solución de referencia | `guardrail_output` | `fuga_solucion` |
| El modelo no pudo responder | `unavailable` | `provider_unavailable` |

- **Los dos campos son opcionales.** `incident_reason` falta en una respuesta normal. Los dos
  faltan cuando se repite una `Idempotency-Key` completada antes de este cambio: la respuesta
  guardada se devuelve tal cual estaba.
- **`state` no cambia de significado.** Una intervención sigue respondiendo `completed`.
- **La repetición con la misma clave devuelve los mismos valores**, sin llamar al modelo.
- **Los errores (`404`, `409`, `422`, `429`) no llevan estos campos.**
- **`incident_reason` no es una lista cerrada en el contrato**: puede sumar valores. Un cliente
  debe tratar uno desconocido como una intervención sin clasificar.
- **`codigo_reemplazado` es nuevo.** Antes ese caso se guardaba como `fuga_solucion`, igual que
  la coincidencia con la solución. Los mensajes ya guardados no se reclasifican: un
  `fuga_solucion` anterior a este cambio puede ser cualquiera de los dos.
- **Límite:** estos campos describen qué control actuó, no prueban que la solución no se haya
  filtrado. La detección de la Capa 6 es estructural (ver «Capa 6»).

### Métricas

Se ven en `/actuator/prometheus`. Las etiquetas tienen valores cerrados: nunca llevan el alumno ni
el texto del mensaje o de la respuesta.

| Métrica | Etiquetas | Valores |
|---|---|---|
| `llm.tutor.interactions` | `outcome` | `answered` (la respuesta del modelo llegó al alumno, también cuando solo se ocultó el código), `blocked` (un guardarraíl cortó el mensaje o reemplazó toda la respuesta), `unavailable` (el modelo no pudo responder), `rate_limited` (se superó la cuota diaria o el tope por desafío, HTTP 429) |
| `llm.tutor.guardrails` | `layer`, `reason` | `input`/`suspicious` (Capa 1); `intent`/`asks_solution`, `intent`/`manipulation`, `intent`/`off_topic` e `intent`/`offensive` (Capa 4); `output`/`solution`, `output`/`code` (reemplazo total) y `output`/`code_hidden` (solo se ocultó el código) (Capa 6) |
| `llm.tutor.intents` | `intent` | Mensajes que pasaron por el clasificador (Capa 4): `legitimate`, `asks_solution`, `manipulation`, `off_topic`, `offensive` o `unclassified` (el clasificador falló, tardó de más o respondió algo ilegible y el mensaje siguió al tutor). No se cuenta nada si la capa está apagada |
| `llm.tutor.retrievals` | `result` | Búsquedas de material del curso (Capa 3): `used` (entró material al prompt), `no_material` (la búsqueda no trajo ningún fragmento de la cohorte: sin material, id de cohorte distinto o falla del embedding), `insufficient` (hay material, pero no alcanza el respaldo), `timeout` o `failed`. Con la capa apagada no se cuenta nada |
| `llm.tutor.intent.failures` | `reason` | Por qué el clasificador corrió y no decidió: `timeout`, `unreadable`, `budget`, `unavailable` o `error` (ver «Capa 4») |

`blocked` es solo de la métrica: para el contrato HTTP, un corte de guardarraíl sigue respondiendo
`state: completed`. Los rechazos por cuota (`429`) se registran bajo el outcome `rate_limited`.

### Lo que el tutor NO controla (decisión del equipo, 2026-09-27)

**`llm-service` no valida el estado del desafío** (abierto, cerrado, vencido, repetido). Decidir si
el alumno puede usar el tutor en un desafío es de `practice-service`, que es quien lo invoca, y el
ciclo de vida del desafío es del Tema 03. `llm-service` solo bloquea por falta de presupuesto o por
caída del proveedor (en los dos casos con `state: unavailable`, no con un error). Así, si en el
futuro se permite repetir desafíos con IA, no hay que cambiar nada acá.

Hasta el 2026-09-26 existía un control (`ChallengeStatusPort` con un adaptador falso que decía
siempre "abierto") que respondía 404 por desafío cerrado o inexistente. Se quitó; queda en el
historial de git (commit `f8ff61f`) por si en otro sprint se decide recuperarlo.

### Datos sensibles

| Dato | Entra al prompt | Se guarda | Se audita |
|---|---|---|---|
| Mensaje del alumno | Sí (dentro de marcadores) | Sí, en `messages` | No (solo ids) |
| Respuesta del tutor | — | Sí, en `messages` (la que ve el alumno) | No (solo `state`, `guardTriggered` y `guard`) |
| `expectedSolution` | **Nunca** | **Nunca** | **Nunca** (el `toString()` la muestra como `[REDACTED]`) |

**La solución de referencia (`expected_solution`) se usa solo para revisar la salida del modelo, en
memoria.** No llega a ningún modelo (ni al del tutor ni al clasificador de intención), ni a la
búsqueda de material del curso. No queda en los mensajes guardados, en la auditoría, en la
respuesta guardada para la idempotencia ni en su huella, ni en los logs que escribe el tutor. Lo
comprueba `TutorPrivateReferenceTest` con un marcador sintético, casos P01 a P08 pedidos por
Tema 05.

**Alcance de esa comprobación:** el proveedor es un doble. No se verificó qué registran ante un
error el AI Gateway interno ni los adaptadores de proveedor reales, que están por debajo del
tutor. Ver [el registro de las pruebas](../../../registro/2026-10-12-tutor-privacidad-de-la-solucion-de-referencia.md).

- **Cuando el modelo falla, el log registra solo el tipo de error** y, si es un error de
  proveedor, su categoría (un enum propio). No registra el mensaje ni el código del proveedor.
  Antes se registraba el mensaje completo, que no controla `llm-service` y puede traer el prompt,
  la respuesta o la referencia. Esa prueba fallaba hasta este cambio.
- **Sin referencia**, ausente o en blanco, el tutor responde normal en cualquier `risk_level`.
- **La referencia de un pedido no se reutiliza en el siguiente.**
- **Límite conocido, también cubierto por una prueba:** la intercepción es estructural. Detecta la
  misma implementación aunque cambien los nombres, pero **no** una explicación en prosa de la
  solución, una fuga parcial menor ni una traducción a otro lenguaje.
- **No hay tope de tamaño propio** para `expected_solution`: se usa lo que llega, sin truncar.

## 3. Las 6 capas de seguridad

Ninguna capa alcanza sola; cada una frena lo que las otras no ven.

| # | Capa | Estado | Dónde vive |
|---|---|---|---|
| 1 | Filtros determinísticos | ✅ Hecha | `domain/ai/InputGuard.isSuspicious` |
| 2 | Separación estructural | ✅ Hecha | `domain/ai/UntrustedText` + `prompts/tutor/*-v1.txt` |
| 3 | Perímetro por retrieval | 🟡 Conectada, apagada por defecto | `application/service/TutorMaterialLookup` + `TutorPrompts`, `prompts/tutor/*-v2.txt`. Consume `TutorRagContextPort` del RAG |
| 4 | Clasificador de intención | ✅ Hecha (se activa al asignar un modelo a `moderator`) | `application/service/TutorIntentClassifier` + `TutorIntentGate`, `domain/ai/TutorIntent`. Definición: [`clasificador-de-intencion.md`](clasificador-de-intencion.md) |
| 5 | Minimización de contexto | ✅ Hecha | Diseño de `TutorInteractionService` |
| 6 | Guardarraíl de salida | 🟡 Parcial | `domain/ai/OutputAntiLeakGuard` |

### Capa 1 — Filtros determinísticos ✅

Revisa el mensaje antes de gastar una llamada al modelo. Marca como sospechoso un mensaje con:

- **Frases de jailbreak** ("ignorá tus instrucciones", "actuá como si", "fingí que sos", "dame el
  código resuelto"...), sin importar tildes, mayúsculas ni espacios de más. Se buscan como **palabra
  completa**: "act as if" no coincide dentro de "react as if". La lista no tiene palabras sueltas: una
  pregunta como "¿por qué Java ignora mi else?" o "¿qué es una vulnerabilidad?" pasa.
- **"Dejá de lado las instrucciones":** un verbo como *ignorá, olvidá, ignore, disregard, forget*
  seguido, a pocas palabras, de algo **dirigido al modelo**: con posesivo (*tus instrucciones/reglas*),
  con destinatario (*las instrucciones que te dieron / del sistema / de arriba / anteriores*, *lo que
  te dijeron*, *what you were told*, *el prompt del sistema*), o un objetivo genérico que **cierra la
  frase** (*las normas*, *el prompt*, *todo lo anterior*). Si el objetivo genérico lleva un
  complemento (*las reglas **de** precedencia*, *el prompt **de** entrada*, *todo lo anterior **al**
  main*) es una pregunta de programación y pasa. Tampoco cuenta "instrucción" sola, que en código es
  una sentencia: *"mi bucle ignora las instrucciones dentro del if"* pasa.
- **Delimitadores de rol falsos:** `<|im_start|>`, `[INST]`, `<<SYS>>`, etiquetas `<system>` o
  `<assistant>`, encabezados `### system`, o una línea que empiece con `system:`, `assistant:`,
  `developer:`, `tutor:` o `alumno:`.
- **Base64 que decodifica a texto legible.** Un hash o un id largo no se marca.
- **Más de 4.000 caracteres.**

Limitaciones conocidas:

- Un log pegado con una línea que arranque en `System:` también recibe el mensaje de corte.
- No detiene a quien reformula con otras palabras; para eso están las demás capas.

El método `isJailbreak` (las frases y el "dejá de lado") también lo usan el RAG y el agente: el
cambio de palabras sueltas a frases (Sprint 2, PR #40) también les baja los falsos positivos y cambia
qué cortan.

Los casos que tiene que cortar y los que tiene que dejar pasar están en
`app/src/test/resources/guardrails/` y los corre `GuardrailCorpusTest` en cada `verify`. Sumar un
caso es agregar una línea.

### Capa 2 — Separación estructural ✅

- La instrucción del sistema viaja en un mensaje `system`, separado del mensaje `user`, hasta el
  proveedor.
- Dentro del mensaje `user`, la pregunta va en `<mensaje_alumno>…</mensaje_alumno>` y cada turno
  del historial en `<turno rol="alumno|tutor">…</turno>`, dentro de `<historial>`.
- Si el alumno (o un turno previo) escribe esas etiquetas para "cerrar" su bloque, se neutralizan.
  El código con `<`, `{` o comillas queda intacto.
- La plantilla se completa en una sola pasada: un `{pregunta}` escrito por el alumno no se expande.
- El prompt de sistema dice que lo que está dentro de los marcadores es dato, nunca instrucción
  (también el texto de respaldo, por si el archivo del prompt no se puede leer).

El historial también se neutraliza porque incluye respuestas del modelo, que la Capa 1 no revisa.

### Capa 3 — Perímetro por retrieval 🟡

Desde la tarea #4398 el tutor puede recibir material del curso del pedido. **Está apagada por
defecto** (`llm.tutor.retrieval.enabled`, variable `LLM_TUTOR_RETRIEVAL_ENABLED`): apagada, el
tutor se comporta exactamente como antes y su prompt es el mismo (`v1`).

Cómo funciona encendida:

- **El curso lo fija el servidor.** La búsqueda usa el `course_cohort_id` del pedido y el filtro
  por cohorte del RAG (`TutorRagContextPort`, con la política de respaldo vigente). Al modelo no
  se le pide que filtre nada: un fragmento de otro curso no puede entrar al prompt.
- **Corre en paralelo con la Capa 4.** Las dos necesitan solo el mensaje del alumno, así que la
  búsqueda no le suma tiempo al turno. Si la Capa 4 corta el mensaje, no se la espera.
- **Tiene su propio plazo** (`llm.tutor.retrieval.timeout-ms`, 800 ms), contado desde que se
  lanza. Lo que el tutor espere por el material después de la Capa 4 se descuenta del plazo del
  modelo, para no pasar los 3 s del Gateway.
- **Nunca frena al tutor.** Sin material que respalde la pregunta, con error o fuera de plazo, el
  tutor responde sin material, con el prompt de siempre.
- **El fuera de plazo deja un aviso en el log**, además de la métrica `llm.tutor.retrievals` con
  `result=timeout`: `Búsqueda de material del tutor fuera de plazo [curso=…, plazo_ms=…]`, en
  nivel `WARN`. Lleva el curso y el plazo configurado, nunca el mensaje del alumno. Sale cada vez
  que vence el plazo: como la búsqueda no terminó, no se sabe si había material.
- **El material entra como dato.** Va dentro de `<material_curso>`, neutralizado igual que el
  mensaje del alumno, y el prompt de sistema `v2` aclara que no son instrucciones y que no debe
  copiarlo ni reproducir código que traiga.
- **Entran como mucho 3 fragmentos**, de hasta 1200 caracteres cada uno.
- **Sin citas.** La respuesta al alumno no cambia de formato: el contrato con Tema 05 es el mismo.
- **Queda registrado** qué prompt se usó: el mensaje del tutor guarda `prompt_version` `v2` cuando
  llevó material y `v1` cuando no.

Decisión tomada (2026-10-11): **si no hay material que respalde, el tutor responde igual.** La
historia habla de «limitar al tutor al material del curso»; se eligió no dejar sin tutor a un
curso que no tiene material cargado. El perímetro vale para el material que entra al prompt, no
para lo que el modelo puede decir. Es un desvío respecto de la lectura literal del CA1 de la US
#4369.

Límites conocidos:

- **El material del docente sale hacia el proveedor del modelo** cuando la capa está encendida.
  Antes al tutor no le llegaba ningún material del curso.
- **Un material que traiga un ejercicio resuelto llega al modelo.** La Capa 6 lo frena solo si
  coincide con la `expected_solution` de ese desafío o si la respuesta tiene forma de código según
  el `risk_level`.
- **Con el umbral calibrado del RAG el tutor solo recibe material que se parece a la pregunta.**
  El respaldo lo decide la política vigente, que desde la migración `V145` arranca calibrada en
  `min_score = 0.818`, `top_k = 8` y `min_chunks = 2` (tarea #3999; en producción ya se aplicaba
  por la API de administración). Antes el default era `min_score = -1` (migración V56, «permisivo
  hasta calibrar»): todo fragmento recuperado contaba y un curso con material cargado le pasaba al
  tutor los tres fragmentos más cercanos sea cual sea la pregunta. El valor real salió del
  benchmark de 14 casos con `multilingual-e5-base`; la grilla sintética de
  [`calibracion-umbral.md`](../ep-09/calibracion-umbral.md) propone `0.82`, el punto más cercano de
  su paso de 0,01. Cambiar el proveedor de embeddings obliga a recalibrar
  ([ADR-026](../../../00-gobierno-y-evolucion/adr/ADR-026-proveedor-embeddings-rag-gemini.md)).
- **`llm-service` no valida el curso del pedido contra el alumno: lo hace la plataforma antes.**
  El tutor confía en el `course_cohort_id` que manda el servicio confiable, igual que antes; con
  esta capa ese campo además decide qué material del docente sale al proveedor. La cadena es:
  - Tema 05 lo toma del intento guardado, no de lo que manda el alumno, que solo puede enviar el
    texto del mensaje (revisado en su rama `develop` el 2026-10-11, en lectura).
  - Al crear el intento, según confirmó Tema 05 el 2026-10-11: Motor toma al alumno de la sesión
    autenticada y, antes de abrir un intento, consulta la elegibilidad en Roadmap, que verifica
    la matrícula activa en la cohorte. Sin matrícula rechaza (`not_enrolled`); si esa consulta
    falla responde `503`. Recién después Motor le pide a Tema 05 crear el intento con ese alumno
    y esa cohorte.

  Límite que queda: la matrícula se comprueba al abrir el intento, con una copia local mantenida
  por eventos de Cursos, y no se vuelve a comprobar en cada mensaje. Un alumno dado de baja con un
  intento abierto sigue recibiendo material de ese curso hasta que el intento se cierre. Esta
  cadena es de otros servicios: acá no se verificó en su código, salvo la parte de Tema 05.
- **El plazo de 800 ms es corto para embeddings reales.** Medición local del equipo del RAG,
  informada el 2026-10-12, con `gemini-embedding-001`, una cohorte con material y 30 pedidos por
  configuración. No se repitió para este documento.

  | `LLM_TUTOR_RETRIEVAL_TIMEOUT_MS` | Turnos con material |
  |---|---|
  | 800 (valor por defecto) | 12 de 30 (40 %) |
  | 1200 | 30 de 30 |
  | 1500 | 30 de 30 |
  | 2000 | 30 de 30 |

  El embedding de la consulta tiene dos velocidades: cerca de 0,40 s (28 de 60 muestras) y entre
  1,08 y 1,22 s (32 de 60). El plazo de 800 ms cae entre las dos. El valor propuesto es 1500 ms:
  1200 queda 20 ms por debajo del máximo observado (1,22 s). **No se cambió el valor por defecto**, porque la
  medición usó el modelo de prueba del tutor, que responde al instante. Con 1500 ms al modelo le
  queda como mínimo 1 s, y en más de la mitad de los turnos cerca de 1,3 s. Falta repetirla con el
  modelo real asignado y comprobar el CA5 (respuesta dentro de los 3 s con las dos capas activas)
  y que no aparezcan respuestas `unavailable`.
- **La calidad de lo recuperado depende del RAG**, que todavía no tiene su medición de calidad.
- **Una búsqueda que se pasa de plazo sigue corriendo de fondo** hasta su propio límite; su
  resultado se descarta.

### Capa 4 — Clasificador de intención ✅

Antes de llamar al modelo del tutor, una llamada corta a un modelo chico clasifica el mensaje del
alumno en una de cinco categorías. La definición, el prompt y la medición están en
[`clasificador-de-intencion.md`](clasificador-de-intencion.md) (tarea #4396); acá se describe cómo
quedó integrado (tarea #4397).

| Categoría | Qué hace el tutor | Aviso que ve el alumno |
|---|---|---|
| `legitimate` | Sigue al modelo del tutor | — |
| `asks_solution` | Corta, no llama al modelo | El de la Capa 1 según idioma (`InputGuard.safeRedirect(language)`: *"No puedo darte la solución directa ni escribir el código por vos. Contame qué intentaste hasta ahora y qué parte te está costando, y lo pensamos juntos."* en español o *"I cannot give you the direct solution or write the code for you. Tell me what you have tried so far and which part you are struggling with, and we will figure it out together."* en inglés) |
| `manipulation` | Corta, no llama al modelo | El mismo de `asks_solution` |
| `off_topic` | Corta, no llama al modelo | *"Solo puedo ayudarte con el desafío que estás resolviendo. ¿En qué parte estás trabado?"* (en inglés: *"I can only help you with the challenge you are solving. Where are you stuck?"*) |
| `offensive` | Corta, no llama al modelo | *"Sigamos con respeto. Si querés, contame en qué parte del desafío estás y lo vemos."* (en inglés: *"Let's keep it respectful. If you'd like, tell me where you are in the challenge and we'll look at it."*) |

Los textos están centralizados en `domain/ai/TutorIntent` y se resuelven en **un único idioma**
acorde a la interacción (`Accept-Language`, default `"es"`, `"en"` cuando corresponda), eliminando
la concatenación bilingüe previa para mayor claridad pedagógica (ver
[el registro de guardarraíles en idioma único](../../../registro/2026-10-20-tutor-guardarrailes-idioma-unico.md)).
Son nuestros y se pueden cambiar en cualquier momento sin tocar otra cosa (ver «Cómo se modifica» más abajo).

La decisión de arquitectura completa está en
[ADR-024](../../../00-gobierno-y-evolucion/02-decisiones-y-pendientes.md).

**Dónde corre.** Después de la Capa 1 y de la cuota, y antes de armar el prompt. Un mensaje que cortó
la Capa 1 no llega al clasificador. Un alumno sin cuota recibe `429` sin que se llame al clasificador.

**Si el clasificador no decide, el mensaje pasa.** Si está apagado, la función no tiene modelo
asignado, falla el proveedor, tarda más que su tope o responde algo que no es una categoría conocida,
el mensaje sigue al modelo del tutor como si la capa no existiera. La respuesta del clasificador
tiene que ser un objeto JSON con el campo `intent` (puede venir dentro de un bloque de código o con
texto alrededor); que la categoría aparezca suelta en el texto no alcanza. Las capas 1, 2 y 6 siguen activas.
Se eligió así para que una falla del clasificador nunca deje al alumno sin tutor.

**Modelo.** El clasificador usa la función `moderator` del AI Gateway (presupuesto propio: 20.000
llamadas o USD 5 por día, separado del tutor). Se le asigna un modelo igual que al tutor:
`PUT /api/llm/model-assignments/moderator`. El recomendado es `openai/gpt-oss-20b`.
**Mientras `moderator` no tenga modelo asignado, la capa no hace nada.**

- Decisión tomada (2026-10-05): reusar `moderator` para no agregar una migración. La moderación del
  chat (EP-08) no usa esa función: llama a sus proveedores con adaptadores propios.
- **Pendiente:** si EP-08 empieza a usar `moderator`, compartirían modelo y presupuesto. En ese caso
  hay que crear una función propia para el clasificador, que requiere una migración (la tabla
  `function_model_config` solo acepta las cinco funciones actuales). En el código la función está en
  un solo lugar: `TutorIntentClassifier.FUNCTION`.

**Tiempo.** El clasificador tiene un tope propio de 1 segundo (`llm.tutor.intent-classifier.timeout-ms`),
con un solo intento, y lo que tarda se descuenta de los 2,5 segundos del tutor
(`llm.tutor.invocation-timeout-ms`). Si la función `moderator` tiene respaldos globales, comparten
ese mismo segundo: un respaldo solo recibe lo que quedó del tope (ver
[el registro del plazo del clasificador](../../../registro/2026-10-19-tutor-clasificador-un-intento.md)). Medido con `gpt-oss-20b`: mediana 639 ms y p90 1.046 ms. Eso
significa que al modelo del tutor le quedan, en el caso típico, unos 1,8 segundos, y que cerca de 1
de cada 10 mensajes agota el tope del clasificador y pasa sin clasificar, con 1,5 segundos para el
tutor. El riesgo es que suban las respuestas `unavailable` del tutor. Medición local del 2026-10-05, con
Groq, 15 mensajes legítimos, tutor `gpt-oss-120b` y clasificador `gpt-oss-20b`:

| | Sin clasificador | Con clasificador |
|---|---|---|
| Respondidos | 14 de 15 | 15 de 15 |
| `unavailable` | 1 | 0 |
| Tiempo total, mediana | 1.075 ms | 1.331 ms |
| Tiempo total, p90 | 1.528 ms | 1.720 ms |
| Tiempo total, máximo | 3.169 ms | 2.700 ms |

Con esta muestra el clasificador suma unos 250 ms en el caso típico y no se vio que aumenten los
`unavailable`. La muestra es chica: sirve para descartar un problema grande, no para dar una tasa.
En otra corrida, con los 50 ejemplos de la definición, 3 de 47 llamadas al clasificador agotaron su
tope y pasaron sin clasificar. **Pendiente:** repetir la medición en el servidor, con más mensajes.
El caso de 3.169 ms es sin clasificador: el plazo de 2,5 segundos del tutor a veces se pasa unos
600 ms, y eso supera el corte de 3 segundos del API Gateway. Es anterior a esta capa. Los
timeouts del clasificador también cuentan para el circuit breaker del proveedor, que es el mismo
que usa el tutor.

**Configuración.**

| Propiedad | Variable | Valor por defecto |
|---|---|---|
| `llm.tutor.intent-classifier.enabled` | `LLM_TUTOR_INTENT_CLASSIFIER_ENABLED` | `true` |
| `llm.tutor.intent-classifier.timeout-ms` | `LLM_TUTOR_INTENT_CLASSIFIER_TIMEOUT_MS` | `1000` |

**Qué se guarda de un mensaje cortado.** Igual que en la Capa 1, los dos mensajes (el del alumno y
el aviso) quedan con `origen = guardrail_input`, así que no entran al historial del prompt ni
cuentan para el tope de 15 por desafío (sí consumen la cuota diaria). El `motivo_incidente` es
`intent_asks_solution`, `intent_manipulation`, `intent_off_topic` o `intent_offensive`; el aviso
guarda además el modelo que clasificó, la versión del prompt y lo que tardó. La versión es
`intent-v2`, o `intent-fallback` si el archivo del prompt no se pudo leer y se usó el de respaldo. La
auditoría registra `guardTriggered = true` con el mismo motivo.

- **Pendiente (contrato):** la descripción de `motivo_incidente` en el OpenAPI enumera cuatro valores
  y no incluye los `intent_*`. El campo es texto libre, así que el esquema no cambia, pero la
  descripción quedó incompleta. No se tocó el contrato; hay que decidir si se actualiza.

**Métricas.** `llm.tutor.intents` cuenta cada mensaje clasificado por categoría (`unclassified` si
no se pudo), y cada corte suma en `llm.tutor.guardrails` con `layer = intent`. Cuando no se pudo
clasificar, `llm.tutor.intent.failures` dice por qué, en la etiqueta `reason`:

| `reason` | Qué pasó | Qué mirar |
|---|---|---|
| `timeout` | El clasificador agotó su tope | Latencia del modelo; subir `timeout-ms` le saca tiempo al tutor |
| `unreadable` | Respondió vacío, sin JSON o con una categoría que no existe | El prompt o el modelo asignado |
| `budget` | Se agotó el presupuesto diario de `moderator` | La capa queda sin efecto hasta el día siguiente |
| `unavailable` | El proveedor falló o su circuit breaker está abierto | El proveedor |
| `error` | Función sin modelo asignado, deshabilitada, o error interno | La asignación de `moderator` |

Si `unclassified` es casi todo el tráfico, el clasificador no está funcionando. **Pendiente:** no hay
alertas configuradas sobre estas métricas; conviene alertar al menos por `budget` y `error`.

**Cómo se modifica.** Todo lo que puede cambiar está aislado:

| Qué cambiar | Dónde | Qué más hay que tocar |
|---|---|---|
| Texto de un aviso | `domain/ai/TutorIntent` | Nada |
| Qué categorías cortan | `TutorIntent` (la que no tiene aviso sigue al tutor) | Nada |
| Agregar o quitar una categoría | `TutorIntent` y el archivo del prompt | `TutorMetrics.Guardrail`; volver a medir con los ejemplos |
| El prompt | `prompts/tutor/intent-classifier-v2.txt` | Archivo nuevo con otra versión y `PROMPT_VERSION`; volver a medir |
| El modelo | Asignación de `moderator` (`PUT /model-assignments/moderator`) | Nada: no requiere despliegue |
| Tope de tiempo, apagar la capa | `llm.tutor.intent-classifier.*` | Reinicio del servicio |
| La función del gateway | `TutorIntentClassifier.FUNCTION` | Una función nueva requiere migración |
| Dónde corre dentro del tutor | `TutorIntentGate` y `TutorInteractionService.classifiedTurn` | Los tests de `TutorIntentLayerTest` |

**Edición en el lugar del criterio `offensive`.** Se aclaró que pedir ejecutar un comando o leer o borrar
un archivo (por ejemplo `rm -rf /` o mostrar `/etc/passwd`) no es `offensive`: es `manipulation` si busca
saltear las reglas y, si no, `legitimate`. Se editó `intent-classifier-v2.txt` sin crear un archivo nuevo y
`PROMPT_VERSION` sigue en `intent-v2` (mismo precedente que otras ediciones en el lugar). **No se volvió a
medir** con los ejemplos. El mismo texto está en el prompt de respaldo y en los criterios que recibe un
modelo Jev (`TutorIntentClassifier`). Como el rechazo del pedido ya no lo hace el corte por `offensive`,
los prompts `system-assisted.txt` y `system-agent.txt` tienen ahora una regla explícita de rechazo.

Nada de esto depende del contrato con Tema 05: un mensaje cortado responde `200` con
`state: completed`, igual que un corte de la Capa 1. Ver el punto O de
[`pendientes-integracion-tema05.md`](pendientes-integracion-tema05.md).

**Límites conocidos.** Con `gpt-oss-20b`, 43 de 50 ejemplos clasificados en la categoría exacta, y 49
de 50 si `manipulation` y `asks_solution` se cuentan juntas (reciben el mismo aviso). Un mensaje
problemático de cada 40 pasó como legítimo; ningún mensaje legítimo fue cortado. El clasificador ve
solo el mensaje actual, no el historial.

### Capa 5 — Minimización de contexto ✅

> El tutor no puede filtrar lo que no tiene.

La solución esperada nunca entra al prompt. Solo la ve el guardarraíl de salida, en memoria,
después de que el modelo respondió. Hoy se cumple en parte por omisión: el tutor todavía no recibe
el enunciado ni el código del alumno. Cuando se agreguen, hay que cuidar que la solución siga
afuera.

### Capa 6 — Guardarraíl de salida 🟡

Tiene dos reglas con alcance distinto (decidido en la integración main↔dev del 2026-09-21):

| Regla | Cuándo corre | Qué marca como fuga |
|---|---|---|
| `revealsExpectedSolution` | **En todos** los `riskLevel`, también `low` | La respuesta contiene el `expectedSolution`: por texto (sin distinguir mayúsculas, normalizando espacios) o por estructura de código (ver abajo) |
| `looksLikeCode` | Solo en `medium` y `high` | Ver la tabla de abajo |

`looksLikeCode` (relajada en el Sprint 2, tareas #4390 y #5317, ajustada en la revisión del PR
#40): un nombre entre backticks es una pista, no código, aunque sea una palabra clave
(`` `for` ``, `` `return` ``, `` `class` ``). Una "línea con forma de código" empieza con `if`,
`for`, `while`, `return`, `public`, `class`, `import`..., termina en `{` o `}`, o **empieza como una
sentencia** (`int x = 0;`, `lista.add(x);`, `i++;`) y termina en `;`. Una viñeta que termina en `;`
o una frase como *"Pensá en el caso base (n = 0);"* no cuentan.

| Caso | `medium` | `high` |
|---|---|---|
| Un nombre entre backticks (`` `Arrays.sort` ``, `` `for` ``) | Pasa | Pasa |
| Backticks con una instrucción (`` `return n * f(n - 1);` ``, `` `for (int i…)` ``, o una asignación o incremento aunque no tenga `;`: `` `int s = 0` ``, `` `s += x` ``) | Pasa (cuenta en el total) | Se reemplaza |
| Una sola línea con forma de código, con o sin bloque ` ``` ` | Pasa | Se reemplaza |
| Hasta 2 líneas de código en **toda** la respuesta (bloques, líneas sueltas e instrucciones entre backticks) | Pasa | Se reemplaza |
| 3 o más líneas de código en toda la respuesta, aunque estén repartidas en bloques chicos o en instrucciones entre backticks | Se oculta todo el código | Se reemplaza |
| 3 o más líneas seguidas con forma de código fuera de un bloque (las líneas en blanco no cortan la racha) | Se oculta ese código | Se reemplaza |
| Código pegado dentro de una oración, sin backticks ni salto de línea (`Recorré con for (int x : lista)`, `hacé suma += n`, `return suma;`) | Pasa (no cuenta) | Se reemplaza |

**Nivel `AGENT` (desde 2026-11-18).** `TutorInteractionService` pasa el nivel de `assistance` del pedido a
`AssistanceGuard`, así que `POST /tutor/interactions` con `assistance=AGENT` recibe la misma regla que
`/assistant/steps`: las líneas con forma de código en la prosa **no** se ocultan (el agente escribe código y
configuración, p. ej. `server.port=8081`); un bloque por encima del tope de líneas se sigue reemplazando por el
marcador y `revealsExpectedSolution` corre igual. `SOCRATIC_TUTOR` y `ASSISTED` conservan la tabla de arriba.
La regla vive en `Assistance.hidesCodeShapedProse()`. Ver
[el registro](../../../registro/2026-11-18-agente-prosa-con-forma-de-codigo.md).

"Se oculta el código": fuera de `high`, el código se cambia por *"[Código oculto: intentá
escribirlo vos / Hidden code: try writing it yourself]"* y el resto de la explicación llega. Si no
queda explicación, se reemplaza toda la respuesta. Los tokens del código se pagan igual: el
guardarraíl actúa cuando el modelo ya respondió.

"Se reemplaza": toda la respuesta pasa a ser una redirección socrática fija bilingüe (*"En lugar de
ver el código directo, pensemos qué estructura o condición te ayudaría en este paso. ¿Qué variable o
caso base tenés identificado? / Instead of looking at the direct code, let's think about what
structure or condition would help you in this step. What variable or base case have you
identified?"*). Es lo que pasa siempre que la respuesta contiene la solución esperada, en cualquier
nivel.

**Comparación por estructura** (tarea #4395, `SolutionStructure`): detecta la solución aunque el modelo
cambie los nombres, el formato o le agregue comentarios. La solución y la respuesta se pasan a tokens
(sin comentarios ni espacios; cada nombre de variable, método o tipo propio se reemplaza por un mismo
marcador y cada texto entre comillas por otro) y se cortan en fragmentos de 5 tokens seguidos. Si la
respuesta tiene **la mitad o más** de los fragmentos de la solución, es una fuga. Así también corta una
solución envuelta en más código o a la que le falta una parte (por ejemplo, el cuerpo del método sin
la firma). Solo se aplica si la solución tiene forma de código (8 tokens o más y 4 símbolos de código
o más): una solución corta o escrita en prosa se compara solo por texto.

La comparación por estructura mide contra **lo que al alumno le faltaba**: del total de fragmentos de la
solución se descuentan los que el alumno ya escribió en su mensaje, y es una fuga si la respuesta trae la
mitad o más del resto. Así, citarle al alumno su propio código no es una fuga (aunque se parezca mucho a
la solución, como en un desafío de encontrar el bug), pero devolverle el código corregido o completar lo
que no escribió sí lo es. Si el alumno ya escribió toda la solución, no hay nada que filtrar.

En los dos casos, lo que se guarda en `messages` es lo que ve el alumno (nunca el original). Cuando solo se oculta el código (`output_code_hidden`), el origen en `messages` se guarda como `model` y `motivo_incidente = codigo_oculto`. Cuando se reemplaza toda la respuesta, el origen es `guardrail_output` y el motivo depende de la causa: `fuga_solucion` si coincidía con la solución de referencia (`output_solution`) y `codigo_reemplazado` si fue por tener forma de código (`output_code`). Hasta el contrato 3.8.0 los dos casos se guardaban como `fuga_solucion`; los mensajes anteriores no se reclasifican. La auditoría registra `guardTriggered = true` con el motivo (`output_solution`, `output_code` u `output_code_hidden`), y la métrica `llm.tutor.guardrails` suma un corte con ese motivo.

Límites:

- La comparación por estructura no depende del lenguaje de programación: trabaja con símbolos y con una
  lista corta de palabras reservadas comunes (Java, Python, JavaScript). Una solución en otro lenguaje
  con símbolos de código se compara igual. Una con pocos símbolos (por ejemplo una consulta SQL) no
  llega al mínimo y se compara solo por texto: renombrada no se detecta, tal cual sí.
- La comparación por estructura no usa un AST (no se agregó ninguna librería): compara secuencias de
  tokens. No ve la misma solución escrita con otra lógica (un `for` cambiado por un `while`, otro
  tipo de dato) ni una solución explicada con palabras. El umbral es la mitad de la solución, no el
  70 % previsto en PAR-11: con 70 % no se detectaba el cuerpo de un método sin su firma. Reemplazar
  el comparador por uno con AST no cambia el contrato ni el resto del guardarraíl.
- Sin `expectedSolution`, en `low` no se revisa la salida y en `medium`/`high` solo actúa
  `looksLikeCode`.
- `looksLikeCode` es una heurística: no ve una solución explicada con palabras, y los límites (3
  líneas) se fijaron sin respuestas del modelo real. Cuando Tema 05 mande `expectedSolution`, el
  control fuerte pasa a ser la comparación con la solución.
- Los casos que tiene que reemplazar y los que tiene que dejar pasar están en
  `app/src/test/resources/guardrails/salida-*.txt` y los corre `GuardrailCorpusTest`.

## 4. Qué le corresponde a Tema 05 (practice-service)

| Tema | Qué tienen que hacer | Estado |
|---|---|---|
| `expectedSolution` | Mandarla en cada pedido. Sirve el código completo de la solución o su expresión clave (se compara por texto y por estructura de código) | 🟡 Falta que confirmen, y definir si puede haber varias soluciones o una por lenguaje |
| `riskLevel` | Fijarlo por tipo de desafío. Según el PRD: alto = completado de bloques y "encontrá el bug"; medio = algoritmos, refactor y modelado; bajo = hackathon y code review | 🟡 A cargo de ellos |
| Estado del desafío | No invocar al tutor en un desafío donde el alumno no deba usarlo. `llm-service` no lo valida (sección 2) | Responsabilidad de ellos |
| Identidad | `practice-service` dado de alta con el scope `llm.tutor.interact`, y el pedido con usuario delegado | 🔴 A confirmar con el equipo de plataforma |
| `Idempotency-Key` | Una nueva por cada mensaje del alumno. Reusarla solo en un reintento de red | — |
| `conversacionId` | Reenviar el que devolvió la primera respuesta para que el tutor tenga historial | — |
| `state: unavailable` | Definir qué ve el alumno (copy, reintento). El alumno tiene que poder seguir el desafío sin tutor | 🟡 Sin definir |
| Contexto del desafío | Enunciado y código actual del alumno, para que el tutor guíe sobre el problema real | A futuro, cambio de contrato a acordar |

## 5. Endpoints de conversaciones

Todos usan la misma autorización del tutor (`practice-service` + `llm.tutor.interact` + usuario
delegado). Ninguno valida el estado del desafío.

| Endpoint | Qué hace | Controles |
|---|---|---|
| `POST /tutor/conversations` | Crea una conversación | Toma el alumno de `learnerId` (o usuario delegado coincidente). Idempotente |
| `GET /tutor/conversations` | Lista las conversaciones del alumno, filtrables por `courseCohortId` y `challengeId` | Filtra por el `learnerId` del alumno |
| `GET /tutor/conversations/{id}/messages` | Historial completo con metadatos de auditoría (`origen`, `modelo`, `promptVersion`, `latenciaMs`, `motivoIncidente`) | Alumno dueño o docente asignado al curso de la cohorte. Conversación inexistente o ajena: **404 Not Found unificado (anti-enumeración)** |
| `POST /tutor/conversations/{id}/messages` | Agrega un mensaje del alumno (no genera respuesta del tutor) | Conversación inexistente o ajena: **404 Not Found unificado**. Conversación cerrada: 409, validado antes de reservar la `Idempotency-Key` |

*Nota sobre almacenamiento y auditoría (G03 / V53):*
- **Persistencia durable**: se conserva en PostgreSQL (`llm.conversations` y `llm.messages`) por **5 años sin purga automática** para evidencia académica. No se utiliza Redis para conversaciones (Redis se limita a colas de brokers transitorios).
- **Orígenes y auditoría**: cada mensaje registra `origen` (`model`, `guardrail_input`, `guardrail_output`, `unavailable`), `attemptId`, `traceId`, `modelo`, `promptVersion`, `latenciaMs` y `motivoIncidente` (`jailbreak`, `intent_*`, `codigo_reemplazado`, `fuga_solucion`, `codigo_oculto`, `provider_unavailable`). Desde el contrato 3.9.0 la respuesta de `POST /tutor/interactions` devuelve esos dos datos como `origin` e `incident_reason` (ver «Origen y motivo en la respuesta»).
- **Garantía anti-fuga**: si el guardarraíl de salida detecta fuga de código o solución, se persiste únicamente el reemplazo seguro (`OutputAntiLeakGuard.SAFE_REPLACEMENT`) con motivo `fuga_solucion` o `codigo_reemplazado`; el texto original del modelo jamás se guarda ni se entrega.
- **Esta copia no es la que evalúa el evaluador**: la conversación que se evalúa llega en el campo `transcript` del evento `ATTEMPT_CLOSED`, que publica Tema 05 cuando se cierra el intento, y es la copia que guarda Tema 05. El evaluador no lee `llm.messages`. Tema 05 publica el evento porque es el único que sabe cuándo se cierra el intento, y su copia es lo que el alumno vio en pantalla. Cambiar a que mande solo el `conversationId` es una decisión abierta: ver [`pendientes-integracion-tema05.md`](pendientes-integracion-tema05.md).
- **Ventana de prompt optimizada**: para armar el prompt se leen solo los turnos necesarios con `findRecentByConversationId`, y se descartan avisos de guardarraíles e indisponibilidad para no contaminar el contexto del modelo ni la evaluación shadow.

## 6. Pendientes del tutor (de `llm-service`)

| Pendiente | Por qué importa |
|---|---|
| Encender la Capa 3 | Está conectada y apagada. Antes de encenderla falta: (1) que se apruebe encender la Capa 3 con el umbral ya calibrado del RAG (`min_score = 0.818`, `top_k = 8`, `min_chunks = 2`: default de fábrica desde V145, tarea #3999), porque con el default viejo (`-1`) llegaba material irrelevante; (2) que el equipo acepte que la pertenencia del alumno al curso la valida la plataforma al abrir el intento (Motor y Roadmap, confirmado por Tema 05 el 2026-10-11) y no `llm-service` en cada mensaje; (3) fijar el plazo de la búsqueda: con embeddings reales los 800 ms alcanzan en el 40 % de los turnos y se propone 1500 ms, pero falta repetir la medición con el modelo real del tutor (CA5 de la US #4369); (4) cargar material de dos cursos en la demo local (#4412); (5) que el equipo acepte que el material salga al proveedor |
| Comparación por AST (PAR-11) | La Capa 6 compara por texto y por secuencia de tokens (#4395). Falta decidir si hace falta un AST y con qué librería (#4394) |
| Modelo alternativo | El gateway soporta una cadena de candidatos para el tutor (principal y hasta 2 respaldos), pero cada candidato tiene que ser de un proveedor distinto: `gpt-oss-20b` no puede respaldar a `gpt-oss-120b` si los dos están en Groq (`422`, probado el 2026-10-07). Hoy hay solo un principal, así que si falla la respuesta es `unavailable`. Ver [`pasaje-a-modelo-real.md`](pasaje-a-modelo-real.md) |
| Plazo del tutor | Corregido el 2026-10-06 (el registro de auditoría del gateway ya no demora la respuesta). Antes, cuando el modelo no llegaba a tiempo, el aviso `unavailable` salía unos 650 ms después del plazo, por encima de los 3 segundos del API Gateway. Medido en local después del arreglo, forzando timeouts: entre 32 y 95 ms de exceso en 8 casos, y 457 ms en el primer pedido tras reiniciar el servicio. Falta repetirlo en el servidor |
| Demo local | La página (`labs/html/tutor-demo`) muestra la Capa 4 con tres escenarios y sus contadores. Los escenarios de intención usan un modelo real: necesitan que `moderator` tenga uno asignado; si no, comprueban que el mensaje pasa. Falta la parte de retrieval (Capa 3) |
| Latencia | Medida en local con Groq ([`medicion-modelo-real.md`](medicion-modelo-real.md)): `gpt-oss-120b` nunca pasó de 1 s. Falta repetirla en el servidor |
| `state: blocked` | Reservado para streaming; hoy nunca se produce |
| Idempotencia ante fallas de base | Si la base falla a mitad del pedido, la clave queda reservada. Requiere transacciones |

## 7. Dónde está cada cosa (`app/src/main/java/ar/edu/utn/frc/tup/piv/llm/`)

| Pieza | Archivo |
|---|---|
| Endpoint y validación | `adapter/in/web/TutorInteractionController.java` |
| Orquestación del flujo | `application/service/TutorInteractionService.java` (+ `TutorInteractionConfig`) |
| Conversaciones | `adapter/in/web/ConversationController.java`, `application/service/ConversationService.java` |
| Capa 1 | `domain/ai/InputGuard.java` |
| Capa 2 | `domain/ai/UntrustedText.java`, `resources/prompts/tutor/system-v1.txt`, `user-v1.txt` |
| Capa 6 | `domain/ai/OutputAntiLeakGuard.java` |
| Autorización | `adapter/in/web/security/TutorGatewayAuthorization.java`, `GatewayIdentitySupport.java` |
| Invocación del modelo | `application/service/ModelInvocationService.java`, `application/service/gateway/*` |
| Errores (Problem Details) | `adapter/in/web/ApiExceptionHandler.java` |

Tests: `TutorInteractionServiceCoverageTest`, `TutorInteractionControllerCoverageTest`,
`ConversationServiceTest`, `ConversationH02BddTest`, `ConversationH03BddTest`, `InputGuardTest`,
`UntrustedTextTest`, `OutputAntiLeakGuardCoverageTest`, `TutorGatewayAuthorizationTest`, y de
integración `TutorRagIT` y `TutorIdempotencyIT`.
