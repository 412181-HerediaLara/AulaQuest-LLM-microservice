# `POST/GET /api/llm/tutor/conversations` y `GET /{id}/messages` — CRUD e histórico

- **Estado:** 🟡 Construido; revisita una decisión previa de no portarlo
- **Contrato:** [`docs/contracts/llm-service-v1.openapi.yaml`](../../../contracts/llm-service.openapi.yaml)
  (`Conversation`, `Message`, `CreateConversationRequest`)
- **Código:** `adapter/in/web/ConversationController`, `application/service/ConversationService`,
  `domain/tutor/{Conversation,Message}`, `adapter/out/persistence/{ConversationRepository,MessageRepository}`.
- **Vista completa y vigente:** [`tutor-como-funciona.md`](tutor-como-funciona.md), sección 5.
  `TutorInteractionService` también los usa internamente para el histórico multi-turno de
  `POST /tutor/interactions` (ver [`interactions.md`](interactions.md)).

> **2026-09-13 — se revisita la decisión de `interactions.md` de no portar este CRUD.**
> Motivo: pedido explícito del usuario de traer **todo** lo de `demoLLMSpringAi` (tutor CRUD +
> histórico + RAG + guardarraíles) a `llm-service`. La decisión anterior no estaba equivocada
> para su momento (el contrato acordado hasta entonces solo definía la interacción síncrona) —
> simplemente cambió el alcance pedido. Este archivo documenta el cambio; `interactions.md` queda
> actualizado con un link acá en vez de seguir afirmando que el CRUD "no está en ningún contrato
> acordado".

## Qué hace

Portado de `demoLLMSpringAi/BE/.../controller/ChatController.java` (CRUD) y
`.../service/TutorSocraticoService.java` (histórico), fusionado en `TutorInteractionService`
existente en vez de un servicio paralelo:

1. **`POST /tutor/conversations`** — crea una conversación (`courseCohortId`, `learnerId`,
   `challengeId` opcional, `titulo`), con idempotencia (`IdempotencyRepository`, operación
   `tutor.conversation.create`) y auditoría. Acepta `learnerId` en el cuerpo si el Gateway usa token
   de servicio sin `X-Delegated-User`.
2. **`GET /tutor/conversations`** — lista las conversaciones del alumno (tomado de `X-Delegated-User`
   o del query parameter `learnerId`), filtrable por `courseCohortId`/`challengeId`. Si no se provee
   alumno responde 400.
3. **`GET /tutor/conversations/{id}/messages`** — histórico completo, ordenado por timestamp.
   Acepta `learnerId` como query param sin usuario delegado. **Conversación inexistente o de otro alumno
   responden ambas 404 Not Found unificado (anti-enumeración)**. Un **docente del curso** (con rol docente
   y el curso asignado en sus detalles) puede consultar la conversación completa de cualquier alumno de su curso,
   viendo todos los turnos y sus metadatos de auditoría completos.
4. **`POST /tutor/conversations/{id}/messages`** (EP05-H03) — agrega un mensaje del alumno, sin
   respuesta del tutor. Acepta `learnerId` en el body o query param. Conversación inexistente o ajena:
   **404 unificado**; conversación cerrada: 409, validado antes de reservar la `Idempotency-Key`.
   Ningún endpoint de conversaciones valida el estado del desafío (decisión del 2026-09-27, ver [`tutor-como-funciona.md`](tutor-como-funciona.md)).
5. **`conversacionId` en `TutorInteractionRequest`/`Response`** (opcional en el request, siempre
   presente en la response) — si no viene, `TutorInteractionService` igual crea una conversación
   de un solo turno de forma transparente. Si viene un `conversacionId` inexistente o de otro alumno,
   responde **404 Not Found** (anti-enumeración). Si viene una conversación válida y abierta,
   carga los últimos turnos de histórico mediante `findRecentByConversationId` (solo los mensajes necesarios,
   excluyendo reemplazos de guardarraíl y avisos de indisponibilidad) y los pasa al prompt.
6. **Regla de identidad**: Si llega `X-Delegated-User` y difiere de `learnerId`, responde 403 Forbidden
   en todas las rutas (`TutorGatewayAuthorization.requireLearner`). Si no viene delegado, se toma
   `learnerId` (obligatorio, 400 si falta), salvo para docentes que auditan la conversación por el id de la misma.

## Registro completo y auditoría de mensajes (G03 / V53)

A partir de la migración `V53__tutor_message_audit_metadata.sql`, cada mensaje en `llm.messages` almacena su trazabilidad completa:
- `attempt_id`: UUID del intento de práctica del alumno (`idx_messages_attempt`).
- `trace_id`: ID de correlación / W3C `traceparent` de la solicitud.
- `origen`: origen explícito de la respuesta:
  - `model`: respuesta generada exitosamente por el LLM.
  - `guardrail_input`: corte preventivo por detección de jailbreak / prompt injection.
  - `guardrail_output`: intervención del guardarraíl anti-fuga (solución esperada o bloque de código reemplazado).
  - `unavailable`: respuesta degradada por caída, timeout, breaker o falla del proveedor.
- `modelo`: identificador del modelo que respondió (ej. `gpt-4o-mini`).
- `prompt_version`: versión de la plantilla de prompt utilizada (`v1`).
- `latencia_ms`: tiempo de respuesta medido en milisegundos.
- `motivo_incidente`: causa registrada ante incidentes de seguridad o servicio (`jailbreak`, `intent_asks_solution`, `intent_manipulation`, `intent_off_topic`, `intent_offensive`, `codigo_reemplazado`, `fuga_solucion`, `codigo_oculto`, `provider_unavailable`).

> [!IMPORTANT]
> **Garantía anti-fuga (CA3):** Si el guardarraíl de salida bloquea una respuesta porque revelaba código o la solución esperada, el texto original generado por el modelo **NUNCA** se persiste en la conversación ni se entrega al alumno. Solo se guarda el reemplazo socrático seguro (`OutputAntiLeakGuard.SAFE_REPLACEMENT`) con el motivo `fuga_solucion` (coincidía con la solución esperada) o `codigo_reemplazado` (tenía forma de código).
>
> **Exclusión de contexto y evaluación shadow (CA4):** Los mensajes con origen `guardrail_input`, `guardrail_output` y `unavailable` se filtran automáticamente al armar el histórico para el prompt siguiente (`recentHistory`) y al muestrear conversaciones para evaluación shadow (`TutorConversationShadowSource`).

## Persistencia y retención duradera (PostgreSQL vs Redis)

- **Almacenamiento durable en PostgreSQL**: Todas las conversaciones y mensajes se conservan en las tablas `llm.conversations` y `llm.messages`. No hay borrado físico de interacciones.
- **Retención de auditoría académica**: Se conservan durante **5 años sin purga automática**, sirviendo como evidencia probatoria de la autoría y la nota del alumno.
- **¿Por qué NO se usa Redis para las conversaciones?**: Redis en esta arquitectura se utiliza exclusivamente como cola interna transitoria y para el bróker asíncrono liviano (`practice-runs`). Las conversaciones son un registro académico duradero que requiere consistencia relacional ACID, integridad referencial y auditoría a largo plazo; por diseño y volumen proyectado, la base de datos PostgreSQL propia es la solución óptima y suficiente.

## Autorización

Reusa `TutorGatewayAuthorization` (mismo scope M2M que el tutor, `llm.tutor.interact`). Permite acceso al alumno propietario y a los docentes asignados al curso de la cohorte (`X-Teacher-Course-Ids` / roles `TEACHER`, `DOCENTE`, `PROFESSOR`). Quien no sea docente del curso o intente acceder a una conversación ajena recibe un 404 unificado anti-enumeración.

## Tests

`ConversationServiceTest` (validación de campos obligatorios, creación, idempotencia, dueño,
conversación cerrada), `ConversationControllerTest`, `ConversationH02BddTest`,
`ConversationH03BddTest` (los tres escenarios de H03), y de integración con Postgres real
`ConversationRepositoryIT`, `MessageRepositoryIT`, `TutorRagIT` y `TutorIdempotencyIT`.
Cobertura al 2026-09-27 (`./mvnw verify`): `ConversationService` 85 % de instrucciones,
`ConversationController` 87 %.
