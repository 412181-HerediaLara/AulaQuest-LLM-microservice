# Integración con Tema 05 · pendientes (2026-09-28)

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
