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
   responden ambas 404 Not Found unificado (anti-enumeración)**.
4. **`POST /tutor/conversations/{id}/messages`** (EP05-H03) — agrega un mensaje del alumno, sin
   respuesta del tutor. Acepta `learnerId` en el body o query param. Conversación inexistente o ajena:
   **404 unificado**; conversación cerrada: 409, validado antes de reservar la `Idempotency-Key`.
   Ningún endpoint de conversaciones valida el estado del desafío (decisión del 2026-09-27, ver [`tutor-como-funciona.md`](tutor-como-funciona.md)).
5. **`conversacionId` en `TutorInteractionRequest`/`Response`** (opcional en el request, siempre
   presente en la response) — si no viene, `TutorInteractionService` igual crea una conversación
   de un solo turno de forma transparente. Si viene un `conversacionId` inexistente o de otro alumno,
   responde **404 Not Found** (anti-enumeración). Si viene una conversación válida y abierta,
   carga los últimos turnos de histórico y los pasa al prompt.
6. **Regla de identidad**: Si llega `X-Delegated-User` y difiere de `learnerId`, responde 403 Forbidden
   en todas las rutas (`TutorGatewayAuthorization.requireLearner`). Si no viene delegado, se toma
   `learnerId` (obligatorio, 400 si falta).

## Qué NO se portó (decisión explícita, no descuido)

- **Lista de keywords de jailbreak propia de `TutorSocraticoService`** — se descarta; se usa
  `InputGuard.isJailbreak` ya existente (unifica las listas que había dispersas en la demo).
- **`ChatController.enviarMensaje`** como endpoint que además genera la respuesta del tutor — no
  existe: pedirle una respuesta al tutor sigue siendo `POST /tutor/interactions` (con
  `conversacionId`). EP05-H03 sí agregó `POST /conversations/{id}/messages`, pero solo registra el
  mensaje del alumno.
- **`state=blocked`** sigue sin producirse (heredado de [`interactions.md`](interactions.md)) —
  esto no cambió con este trabajo.

## Autorización

Reusa `TutorGatewayAuthorization` (mismo scope M2M que el tutor, `llm.tutor.interact`) — a
diferencia de RAG (EP-09), que sí tiene un scope propio por ser una épica distinta.

## Tests

`ConversationServiceTest` (validación de campos obligatorios, creación, idempotencia, dueño,
conversación cerrada), `ConversationControllerTest`, `ConversationH02BddTest`,
`ConversationH03BddTest` (los tres escenarios de H03), y de integración con Postgres real
`ConversationRepositoryIT`, `MessageRepositoryIT`, `TutorRagIT` y `TutorIdempotencyIT`.
Cobertura al 2026-09-27 (`./mvnw verify`): `ConversationService` 85 % de instrucciones,
`ConversationController` 87 %.
