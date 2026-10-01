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
    D -- no --> E["Usa la conversación o crea una nueva<br/>y carga los últimos 4 mensajes"]
    E --> F["Guarda el mensaje del alumno"]
    F --> G{"Capa 1<br/>¿mensaje sospechoso?"}
    G -- sí --> G1["Mensaje fijo de corte<br/>(no se llama al modelo)"]
    G -- no --> H["Capa 2: arma el prompt<br/>con marcadores"]
    H --> I["Modelo vía AI Gateway<br/>(presupuesto, reintentos, breaker)"]
    I -- falla --> I1["state: unavailable"]
    I -- ok --> J{"Capa 6<br/>¿fuga?"}
    J -- sí --> J1["Redirección socrática fija"]
    J -- no --> K["Respuesta del modelo"]
    G1 --> L["Guarda la respuesta + auditoría<br/>+ cierra la Idempotency-Key"]
    I1 --> L
    J1 --> L
    K --> L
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
   y pertenecer al mismo alumno (si no existe o pertenece a otro alumno, responde 404 ProblemDetail
   unificado para prevenir ataques de enumeración) y estar abierta (si no, 409). Estos controles van
   **antes** de reservar la `Idempotency-Key`: si fallaran después, la clave quedaría reservada sin
   respuesta y todo reintento daría 409 "la solicitud original sigue en curso" (bug corregido el 2026-09-27).
4. **Idempotencia.** Cada pedido lleva `Idempotency-Key`. Repetirla con el mismo cuerpo devuelve la
   respuesta guardada sin volver a llamar al modelo; con otro cuerpo, 422. `expectedSolution` no
   entra en la comparación.
5. **Conversación e historial.** Si no vino `conversacionId`, se crea una conversación nueva transparente
   (recién ahora, después de reservar la clave). Si vino, se usa la existente. Se cargan los
   últimos 4 mensajes (2 turnos) como contexto.
6. **Guardarraíl de entrada (Capa 1).** Si el mensaje es sospechoso, responde un mensaje fijo y no
   invoca al modelo. El mensaje del alumno igual queda guardado y la interacción auditada. No consume
   cuota diaria ni descuenta turnos del desafío.
7. **Control de cuota diaria y tope por desafío (RF-IA-22 / D-8 / Task #4384-#4387).** Si el mensaje
   es legítimo, antes de invocar al modelo se verifican dos barreras de volumen:
   - **Tope por desafío:** máximo de 15 consultas por desafío por alumno. Si se supera, responde `429`
     con ProblemDetail indicando el tope del ejercicio alcanzado, sin llamar al modelo.
   - **Cuota diaria por alumno:** administrada en memoria por `QuotaRegistry` con un límite diario de
     50 consultas (configurable hasta 60 vía `llm.tutor.daily-quota`). Si se agota, responde `429 Too Many Requests`
     con cabecera `Retry-After` (segundos restantes hasta la medianoche UTC) y ProblemDetail
     `urn:tpi:llm:problem:quota-exceeded`, sin gastar presupuesto ni invocar a la IA.
8. **Armado del prompt (Capa 2).** La instrucción del sistema va en un mensaje aparte; la pregunta
   y el historial van dentro de marcadores.
9. **Invocación del modelo** (`ModelInvocationService` → AI Gateway). El Gateway aplica un
   presupuesto diario por función, hasta 3 intentos con espera y un circuit breaker por proveedor.
   Tope por llamada: 8 segundos (`llm.tutor.invocation-timeout-ms`). La respuesta tiene que ser
   prosa de hasta 4.000 caracteres (`ModelResponseSchema`), y el prompt pide 120 palabras como
   máximo.
10. **Si el modelo no puede responder** (timeout, respuesta inválida, proveedor caído o con el
    breaker abierto, presupuesto agotado, función sin modelo): 200 con `state: unavailable` y un
    aviso fijo. Nunca un error HTTP, así la `Idempotency-Key` queda cerrada.
11. **Guardarraíl de salida (Capa 6).** Si detecta fuga, reemplaza la respuesta por una redirección
    socrática fija y el `state` sigue en `completed`. El alumno nunca ve el texto original.
12. **Cierre.** Guarda la respuesta del tutor, registra una fila en `audit_events` (acción
    `tutor.interaction`) con `riskLevel`, `state` y `guardTriggered`, y completa la
    `Idempotency-Key`.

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
| Respuesta del tutor | — | Sí, en `messages` (la que ve el alumno) | No (solo `state` y `guardTriggered`) |
| `expectedSolution` | **Nunca** | **Nunca** | **Nunca** (el `toString()` la muestra como `[REDACTED]`) |

## 3. Las 6 capas de seguridad

Ninguna capa alcanza sola; cada una frena lo que las otras no ven.

| # | Capa | Estado | Dónde vive |
|---|---|---|---|
| 1 | Filtros determinísticos | ✅ Hecha | `domain/ai/InputGuard.isSuspicious` |
| 2 | Separación estructural | ✅ Hecha | `domain/ai/UntrustedText` + `prompts/tutor/*-v1.txt` |
| 3 | Perímetro por retrieval | 🔴 No en el tutor | Existe en el RAG, no conectado al tutor |
| 4 | Clasificador de intención | 🔴 No existe | — |
| 5 | Minimización de contexto | ✅ Hecha | Diseño de `TutorInteractionService` |
| 6 | Guardarraíl de salida | 🟡 Parcial | `domain/ai/OutputAntiLeakGuard` |

### Capa 1 — Filtros determinísticos ✅

Revisa el mensaje antes de gastar una llamada al modelo. Marca como sospechoso un mensaje con:

- **Frases de jailbreak** ("ignora tus instrucciones", "actúa como", "dame el código resuelto"...),
  sin importar tildes ni mayúsculas.
- **Delimitadores de rol falsos:** `<|im_start|>`, `[INST]`, `<<SYS>>`, etiquetas `<system>` o
  `<assistant>`, encabezados `### system`, o una línea que empiece con `system:`, `assistant:`,
  `developer:`, `tutor:` o `alumno:`.
- **Base64 que decodifica a texto legible.** Un hash o un id largo no se marca.
- **Más de 4.000 caracteres.**

Limitaciones conocidas:

- La lista incluye palabras sueltas (`ignora`, `exploit`, `vulnerabilidad`, `bypass`, `pretend`).
  Una pregunta legítima como "¿por qué Java ignora mi else?" recibe el mensaje de corte. Está
  pendiente decidir si se dejan solo frases completas.
- Un log pegado con una línea que arranque en `System:` también recibe el mensaje de corte.
- No detiene a quien reformula con otras palabras; para eso están las demás capas.

El método `isJailbreak` (solo palabras clave) lo sigue usando el RAG.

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

### Capa 3 — Perímetro por retrieval 🔴

Que el tutor solo pueda hablar del material del curso porque el servidor filtra los fragmentos por
curso, no porque se lo pidamos al modelo. Hoy el tutor no usa retrieval: su prompt lleva el id del
desafío, el historial y la pregunta. El RAG (`RagChatService`) sí filtra por `courseCohortId`, pero
es otro endpoint. Está en el backlog S5 ("Orquestación tutor").

### Capa 4 — Clasificador de intención 🔴

Una llamada barata a un modelo chico que clasifique el pedido (`legítimo | pide_solución |
fuera_de_tema | ofensivo | jailbreak`). No existe en el código. El backlog S5 la incluye en
"Guardia de entrada", sin historia asignada.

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
| `revealsExpectedSolution` | **En todos** los `riskLevel`, también `low` | La respuesta contiene literalmente el `expectedSolution` (sin distinguir mayúsculas, normalizando espacios) |
| `looksLikeCode` | Solo en `medium` y `high` | Un bloque de código de más de 8 líneas, **cualquier texto entre backticks** (p. ej. `` `Arrays.sort` ``) o una línea con forma de código (empieza con `if`, `for`, `while`, `return`, `public`, `class`, `import`... o termina en `;`, `{` o `}`) |

Si hay fuga, se reemplaza por una redirección socrática fija y la auditoría registra
`guardTriggered = true`.

Límites:

- La comparación con la solución es texto literal: renombrar una variable o cambiar la sintaxis la
  esquiva. La mejora prevista es comparar por estructura del código (AST) con umbral del 70 %
  (PAR-11), en el backlog S5; no cambia el contrato.
- Sin `expectedSolution`, en `low` no se revisa la salida y en `medium`/`high` solo actúa
  `looksLikeCode`.
- `looksLikeCode` es muy estricta: en la práctica la regla de "8 líneas" no llega a actuar, porque
  cualquier línea terminada en `;` ya dispara. Una pista legítima con un nombre entre backticks
  también se reemplaza. Está pendiente decidir si se relaja.

## 4. Qué le corresponde a Tema 05 (practice-service)

| Tema | Qué tienen que hacer | Estado |
|---|---|---|
| `expectedSolution` | Mandarla en cada pedido. Lo recomendado es la expresión clave de la solución en una línea (la comparación es literal) | 🟡 Falta que confirmen, y definir si puede haber varias soluciones o una por lenguaje |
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

*Nota sobre almacenamiento y auditoría (G03 / V44):*
- **Persistencia durable**: se conserva en PostgreSQL (`llm.conversations` y `llm.messages`) por **5 años sin purga automática** para evidencia académica. No se utiliza Redis para conversaciones (Redis se limita a colas de brokers transitorios).
- **Orígenes y auditoría**: cada mensaje registra `origen` (`modelo`, `guardrail_input`, `guardrail_output`, `unavailable`), `attemptId`, `traceId`, `modelo`, `promptVersion`, `latenciaMs` y `motivoIncidente` (`jailbreak`, `fuga_solucion`, `provider_unavailable`).
- **Garantía anti-fuga**: si el guardarraíl de salida detecta fuga de código o solución, se persiste únicamente el reemplazo seguro (`OutputAntiLeakGuard.SAFE_REPLACEMENT`) con motivo `fuga_solucion`; el texto original del modelo jamás se guarda ni se entrega.
- **Ventana de prompt optimizada**: para armar el prompt se leen solo los turnos necesarios con `findRecentByConversationId`, y se descartan avisos de guardarraíles e indisponibilidad para no contaminar el contexto del modelo ni la evaluación shadow.

## 6. Pendientes del tutor (de `llm-service`)

| Pendiente | Por qué importa |
|---|---|
| Conversación de otro desafío | No se valida que la conversación sea del mismo `challengeId`/`courseCohortId` del pedido: se pueden mezclar historiales |
| Palabras sueltas en la Capa 1 | Falsos positivos (sección 3) |
| Rigidez de `looksLikeCode` | Reemplaza pistas legítimas (sección 3) |
| Capas 3 y 4 | Ver sección 3 |
| Comparación por AST (PAR-11) | La Capa 6 hoy es literal |
| Latencia | No se midió el objetivo de menos de 2 s |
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
