# Adenda — cable `snake_case` de `llm-service` (HTTP)

> **Estado:** vigente desde 2026-10-04 (migración a `snake_case` de la ronda HTTP, plan
> `snake-case-wire`). **Alcance:** todo lo que entra y sale del servicio por HTTP.
> **Fuera de alcance de esta ronda:** eventos Kafka (salvo los de moderación, ver §8), cola/outbox y el `POST` saliente a
> `notifications-service` (ver §8).
>
> **Qué es:** la tabla de renombres `nombre anterior → nombre nuevo` que consumen el front y
> los demás equipos, armada desde los contratos ya migrados (`docs/contracts/llm-service.openapi.yaml`,
> `docs/contracts/llm-service-v1-moderacion.openapi.yaml`) y desde el código (la anotación
> `@JsonProperty` de cada DTO de frontera en
> `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/`). Cada fila cita su origen:
> el contrato, o el `archivo:línea` donde vive la anotación `@JsonProperty`.

## 1. La regla

Todo el cable HTTP viaja en **`snake_case`**; **por dentro el código sigue en `camelCase`**. El
mecanismo es un `@JsonProperty("snake_case")` **explícito** sobre cada componente multi-palabra del
DTO de frontera:

- **Sin** estrategia global de Jackson (`spring.jackson.property-naming-strategy`) y **sin**
  `@JsonNaming`: la anotación queda scoped al campo y greppable en revisión.
- **Sin** `@JsonAlias`: solo se **acepta** `snake_case`. Un body con el nombre viejo en camelCase
  responde `400` en los campos obligatorios y deja caer en silencio los opcionales.
- Los nombres de una sola palabra (`titulo`, `estado`, `decision`, `page`…) ya son `snake_case` y no
  se anotan. Solo cambian los de varias palabras (`conversacionId` → `conversacion_id`).
- Regla de conversión: `snake = camel.replaceAll("([a-z0-9])([A-Z])", "$1_$2").toLowerCase(Locale.ROOT)`.
- **No cambian:** valores de enums (`DRAFT`, `ALLOW`, `BAJA`…), `path params` y headers
  (`X-Request-Id`, `traceparent`, `Idempotency-Key`, `If-Match`), las claves que son DATO
  (`AUTONOMY`, `MULTIPLE_CHOICE`, `transcript`, `challengeContext`, claves de mapas dinámicos), los
  clientes salientes a terceros (Groq, OpenAI, Anthropic, Gemini, YouTube), las claves MDC/log y los
  prompts al LLM.

Un endpoint que devolvía un tipo interno (de `domain/`, `application/`, `persistence/` o de un
`provider-*`) pasa a devolver un **DTO de frontera** en `adapter/in/web/dto/<feature>/` o
`<módulo>/api/dto/` con `static from(...)`; un body que se enlazaba a un tipo interno pasa a un DTO
de request con `toCommand()`/`toX()`. El interior (`domain/`, `application/`, persistencia, JSONB)
no cambia de formato ni de firma.

## 2. problem+json (extensiones RFC 7807)

Se renombraron en el origen (`ApiExceptionHandler`) y se fijan con pruebas de claves exactas.

| Superficie | Nombre anterior | Nombre nuevo | Origen |
|---|---|---|---|
| problem+json | `retryAfter` | `retry_after` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/ApiExceptionHandler.java:227` |
| problem+json | `requestId` | `request_id` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/ApiExceptionHandler.java:461` |

Ya viajaban en `snake_case` y **no** se tocan: `error`, `code`, `field`, `limit`, `violations`,
`function`, `pending_question_ids`, `affected_question_ids`, `provider_code`, `appeal_id`,
`thread_id`.

## 3. Query params

| Superficie | Nombre anterior | Nombre nuevo | Origen |
|---|---|---|---|
| query param | `learnerId` | `learner_id` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/ConversationController.java:87` |
| query param | `courseCohortId` | `course_cohort_id` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/ConversationController.java:88` |
| query param | `challengeId` | `challenge_id` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/ConversationController.java:89` |
| query param | `courseCohortId` | `course_cohort_id` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/RagController.java:83` |
| query param | `courseId` | `course_id` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/moderation/api/ModerationIncidentQueryController.java:48` |

Los `path params` y los headers **no** cambian.

## 4. Cuerpos HTTP por superficie

Las filas salen de las anotaciones `@JsonProperty` ya migradas en el worktree de integración; el
nombre Java es el componente camelCase equivalente. La misma asignación puede repetirse en más de
una superficie; se lista una vez por superficie para que cada consumidor encuentre su endpoint.

### HTTP body · RAG y soporte

| Superficie | Nombre anterior | Nombre nuevo | Origen |
|---|---|---|---|
| HTTP body · RAG y soporte | `base64Data` | `base64_data` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/rag/ImageDetectionResponse.java:12` |
| HTTP body · RAG y soporte | `chunkCount` | `chunk_count` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/rag/RagDocumentResponse.java:16` |
| HTTP body · RAG y soporte | `chunkIndex` | `chunk_index` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/rag/DocumentChunkResponse.java:14` |
| HTTP body · RAG y soporte | `conversacionId` | `conversacion_id` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/rag/RagChatResponse.java:17` |
| HTTP body · RAG y soporte | `documentId` | `document_id` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/rag/DocumentChunkResponse.java:11` |
| HTTP body · RAG y soporte | `documentIds` | `document_ids` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/RagController.java:260` |
| HTTP body · RAG y soporte | `elementosEncontrados` | `elementos_encontrados` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/rag/DiagramDecodeRequest.java:14` |
| HTTP body · RAG y soporte | `excludeSuspectChunks` | `exclude_suspect_chunks` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/rag/RagSupportPolicyRequest.java:12` |
| HTTP body · RAG y soporte | `fileName` | `file_name` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/rag/RagDocumentResponse.java:13` |
| HTTP body · RAG y soporte | `fileSizeBytes` | `file_size_bytes` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/rag/RagDocumentResponse.java:14` |
| HTTP body · RAG y soporte | `imageIndex` | `image_index` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/rag/DiagramDecodeRequest.java:9` |
| HTTP body · RAG y soporte | `mensajeValidacion` | `mensaje_validacion` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/rag/RagChatResponse.java:12` |
| HTTP body · RAG y soporte | `mermaidCode` | `mermaid_code` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/rag/DiagramDecodeRequest.java:13` |
| HTTP body · RAG y soporte | `minChunks` | `min_chunks` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/rag/RagSupportPolicyRequest.java:11` |
| HTTP body · RAG y soporte | `minScore` | `min_score` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/rag/RagSupportPolicyRequest.java:9` |
| HTTP body · RAG y soporte | `pageCount` | `page_count` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/rag/RagDocumentResponse.java:15` |
| HTTP body · RAG y soporte | `pendingChunks` | `pending_chunks` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/rag/RagDocumentViewResponse.java:19` |
| HTTP body · RAG y soporte | `previewText` | `preview_text` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/rag/RagDocumentResponse.java:17` |
| HTTP body · RAG y soporte | `rolTutor` | `rol_tutor` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/rag/RagChatResponse.java:15` |
| HTTP body · RAG y soporte | `similarityScore` | `similarity_score` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/rag/DocumentChunkResponse.java:16` |
| HTTP body · RAG y soporte | `textoExtracto` | `texto_extracto` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/rag/RagChatResponse.java:42` |
| HTTP body · RAG y soporte | `tipoDiagrama` | `tipo_diagrama` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/rag/DiagramDecodeRequest.java:49` |
| HTTP body · RAG y soporte | `titleHint` | `title_hint` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/rag/ImageDetectionResponse.java:13` |
| HTTP body · RAG y soporte | `tituloDetectado` | `titulo_detectado` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/rag/DiagramDecodeRequest.java:48` |
| HTTP body · RAG y soporte | `tokensGastados` | `tokens_gastados` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/rag/RagChatResponse.java:13` |
| HTTP body · RAG y soporte | `updatedAt` | `updated_at` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/rag/RagSupportPolicyResponse.java:15` |
| HTTP body · RAG y soporte | `updatedBy` | `updated_by` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/rag/RagSupportPolicyResponse.java:16` |
| HTTP body · RAG y soporte | `uploadedAt` | `uploaded_at` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/rag/RagDocumentResponse.java:12` |

### HTTP body · agent (mentions)

| Superficie | Nombre anterior | Nombre nuevo | Origen |
|---|---|---|---|
| HTTP body · agent (mentions) | `cohortId` | `cohort_id` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/agent/AgentMentionRequest.java:19` |
| HTTP body · agent (mentions) | `documentName` | `document_name` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/agent/MentionCitationDto.java:13` |
| HTTP body · agent (mentions) | `messageId` | `message_id` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/agent/AgentMentionRequest.java:16` |
| HTTP body · agent (mentions) | `pageNumber` | `page_number` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/agent/MentionCitationDto.java:14` |
| HTTP body · agent (mentions) | `replyText` | `reply_text` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/agent/AgentMentionResponse.java:11` |
| HTTP body · agent (mentions) | `senderRole` | `sender_role` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/agent/AgentMentionRequest.java:26` |
| HTTP body · agent (mentions) | `studentId` | `student_id` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/agent/AgentMentionRequest.java:29` |
| HTTP body · agent (mentions) | `threadId` | `thread_id` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/agent/AgentMentionRequest.java:22` |

### HTTP body · calibración

| Superficie | Nombre anterior | Nombre nuevo | Origen |
|---|---|---|---|
| HTTP body · calibración | `activatedAt` | `activated_at` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/calibration/ActiveCalibrationResponse.java:12` |
| HTTP body · calibración | `calibrationRunId` | `calibration_run_id` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/calibration/ActiveCalibrationResponse.java:11` |
| HTTP body · calibración | `challengeIds` | `challenge_ids` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/CalibrationActivationController.java:118` |
| HTTP body · calibración | `configuredAt` | `configured_at` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/calibration/InstitutionalProfileResponse.java:11` |
| HTTP body · calibración | `courseId` | `course_id` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/calibration/ActiveCalibrationResponse.java:10` |
| HTTP body · calibración | `createdAt` | `created_at` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/calibration/CalibrationRunResponse.java:21` |
| HTTP body · calibración | `dimensionErrors` | `dimension_errors` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/InstitutionalCalibrationController.java:168` |
| HTTP body · calibración | `expirationReason` | `expiration_reason` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/calibration/CalibrationRunResponse.java:25` |
| HTTP body · calibración | `failureCode` | `failure_code` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/calibration/CalibrationRunResponse.java:23` |
| HTTP body · calibración | `failureDetail` | `failure_detail` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/calibration/CalibrationRunResponse.java:24` |
| HTTP body · calibración | `finishedAt` | `finished_at` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/calibration/CalibrationRunResponse.java:22` |
| HTTP body · calibración | `goldenSetVersionId` | `golden_set_version_id` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/CalibrationRunController.java:166` |
| HTTP body · calibración | `lockedChallengeIds` | `locked_challenge_ids` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/CalibrationActivationController.java:112` |
| HTTP body · calibración | `maeFinal` | `mae_final` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/calibration/CalibrationRunResponse.java:18` |
| HTTP body · calibración | `maeSpread` | `mae_spread` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/calibration/StabilityGroupResponse.java:13` |
| HTTP body · calibración | `maxIndividualError` | `max_individual_error` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/calibration/CalibrationRunResponse.java:19` |
| HTTP body · calibración | `migrableChallengeIds` | `migrable_challenge_ids` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/CalibrationActivationController.java:111` |
| HTTP body · calibración | `modelDeploymentId` | `model_deployment_id` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/calibration/CalibrationRunResponse.java:17` |
| HTTP body · calibración | `previewToken` | `preview_token` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/CalibrationActivationController.java:110` |
| HTTP body · calibración | `rubricVersionId` | `rubric_version_id` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/CalibrationRunController.java:165` |

### HTTP body · contrato OpenAPI

| Superficie | Nombre anterior | Nombre nuevo | Origen |
|---|---|---|---|
| HTTP body · contrato OpenAPI | `caseId` | `case_id` | `docs/contracts/llm-service.openapi.yaml` |
| HTTP body · contrato OpenAPI | `copyFromBaseVersionId` | `copy_from_base_version_id` | `docs/contracts/llm-service.openapi.yaml` |
| HTTP body · contrato OpenAPI | `displayOrder` | `display_order` | `docs/contracts/llm-service.openapi.yaml` |
| HTTP body · contrato OpenAPI | `finalError` | `final_error` | `docs/contracts/llm-service.openapi.yaml` |
| HTTP body · contrato OpenAPI | `humanFinalScore` | `human_final_score` | `docs/contracts/llm-service.openapi.yaml` |
| HTTP body · contrato OpenAPI | `modelFinalScore` | `model_final_score` | `docs/contracts/llm-service.openapi.yaml` |
| HTTP body · contrato OpenAPI | `modelScores` | `model_scores` | `docs/contracts/llm-service.openapi.yaml` |
| HTTP body · contrato OpenAPI | `occurredAt` | `occurred_at` | `docs/contracts/llm-service.openapi.yaml` |

### HTTP body · evaluación

| Superficie | Nombre anterior | Nombre nuevo | Origen |
|---|---|---|---|
| HTTP body · evaluación | `assignmentId` | `assignment_id` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/evaluation/PendingEvaluationResponse.java:12` |
| HTTP body · evaluación | `evaluatedAt` | `evaluated_at` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/evaluation/AttemptEvaluationResponse.java:17` |
| HTTP body · evaluación | `externalChallengeId` | `external_challenge_id` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/evaluation/EligibleInteractionResponse.java:11` |
| HTTP body · evaluación | `lockedAt` | `locked_at` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/evaluation/ChallengeAssignmentResponse.java:12` |
| HTTP body · evaluación | `queuedAt` | `queued_at` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/evaluation/PendingEvaluationResponse.java:16` |

### HTTP body · gateway

| Superficie | Nombre anterior | Nombre nuevo | Origen |
|---|---|---|---|
| HTTP body · gateway | `avgLatencyMs` | `avg_latency_ms` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/gateway/GatewayUsageSummaryResponse.java:15` |
| HTTP body · gateway | `byFunction` | `by_function` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/GatewayUsageController.java:74` |
| HTTP body · gateway | `costUsd` | `cost_usd` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/gateway/GatewayBudgetSnapshotResponse.java:13` |
| HTTP body · gateway | `inputTokens` | `input_tokens` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/gateway/GatewayCallRecordResponse.java:17` |
| HTTP body · gateway | `latencyMs` | `latency_ms` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/gateway/GatewayCallRecordResponse.java:15` |
| HTTP body · gateway | `maxCalls` | `max_calls` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/gateway/GatewayBudgetLimitResponse.java:8` |
| HTTP body · gateway | `maxCostUsd` | `max_cost_usd` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/gateway/GatewayBudgetLimitResponse.java:9` |
| HTTP body · gateway | `outputTokens` | `output_tokens` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/gateway/GatewayCallRecordResponse.java:18` |

### HTTP body · generador

| Superficie | Nombre anterior | Nombre nuevo | Origen |
|---|---|---|---|
| HTTP body · generador | `acknowledgeRetiredSources` | `acknowledge_retired_sources` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/GenerationDraftController.java:215` |
| HTTP body · generador | `approvedAt` | `approved_at` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/GenerationDraftController.java:226` |
| HTTP body · generador | `approvedBy` | `approved_by` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/GenerationDraftController.java:225` |
| HTTP body · generador | `correctAnswer` | `correct_answer` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/GenerationDraftController.java:201` |
| HTTP body · generador | `correctOptionIndex` | `correct_option_index` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/GenerationDraftController.java:200` |
| HTTP body · generador | `difficultyPercent` | `difficulty_percent` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/GenerationRequestController.java:126` |
| HTTP body · generador | `expectedAnswer` | `expected_answer` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/GenerationDraftController.java:202` |
| HTTP body · generador | `failureReasons` | `failure_reasons` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/GenerationDraftController.java:260` |
| HTTP body · generador | `focusTopic` | `focus_topic` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/GenerationRequestController.java:128` |
| HTTP body · generador | `generationFailed` | `generation_failed` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/GenerationDraftController.java:259` |
| HTTP body · generador | `generationRequestId` | `generation_request_id` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/GenerationDraftController.java:219` |
| HTTP body · generador | `instructionSuspect` | `instruction_suspect` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/GenerationDraftController.java:304` |
| HTTP body · generador | `pageFrom` | `page_from` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/GenerationRequestController.java:142` |
| HTTP body · generador | `pageTo` | `page_to` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/GenerationRequestController.java:143` |
| HTTP body · generador | `regenerationsLeft` | `regenerations_left` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/GenerationDraftController.java:258` |
| HTTP body · generador | `regenerationsUsed` | `regenerations_used` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/GenerationDraftController.java:257` |
| HTTP body · generador | `reviewStatus` | `review_status` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/GenerationDraftController.java:211` |
| HTTP body · generador | `startedAt` | `started_at` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/GenerationRequestController.java:158` |
| HTTP body · generador | `totalQuestions` | `total_questions` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/GenerationRequestController.java:124` |
| HTTP body · generador | `typePercent` | `type_percent` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/GenerationRequestController.java:125` |

### HTTP body · golden sets

| Superficie | Nombre anterior | Nombre nuevo | Origen |
|---|---|---|---|
| HTTP body · golden sets | `baseCaseCount` | `base_case_count` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/goldenset/GoldenSetUpdateProposalResponse.java:15` |
| HTTP body · golden sets | `basedOnVersionId` | `based_on_version_id` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/goldenset/CourseGoldenSetVersionResponse.java:13` |
| HTTP body · golden sets | `baseVersion` | `base_version` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/goldenset/GoldenSetUpdateProposalResponse.java:14` |
| HTTP body · golden sets | `baseVersionId` | `base_version_id` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/goldenset/GoldenSetUpdateProposalResponse.java:13` |
| HTTP body · golden sets | `courseFamilyId` | `course_family_id` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/goldenset/GoldenSetUpdateProposalResponse.java:12` |
| HTTP body · golden sets | `detectedAt` | `detected_at` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/goldenset/GoldenSetUpdateProposalResponse.java:16` |
| HTTP body · golden sets | `familyId` | `family_id` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/goldenset/CourseGoldenSetVersionResponse.java:10` |
| HTTP body · golden sets | `referenceScores` | `reference_scores` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/goldenset/GoldenSetCaseInputRequest.java:13` |
| HTTP body · golden sets | `reviewState` | `review_state` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/goldenset/GoldenSetCaseSummaryResponse.java:12` |
| HTTP body · golden sets | `scoreJustifications` | `score_justifications` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/goldenset/GoldenSetCaseInputRequest.java:14` |

### HTTP body · modelos

| Superficie | Nombre anterior | Nombre nuevo | Origen |
|---|---|---|---|
| HTTP body · modelos | `modelId` | `model_id` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/model/ModelDeploymentResponse.java:12` |
| HTTP body · modelos | `modelVersion` | `model_version` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/model/ModelDeploymentResponse.java:13` |
| HTTP body · modelos | `principalModelDeploymentId` | `principal_model_deployment_id` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/ModelAssignmentController.java:128` |

### HTTP body · moderación

| Superficie | Nombre anterior | Nombre nuevo | Origen |
|---|---|---|---|
| HTTP body · moderación | `appealId` | `appeal_id` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/moderation/api/dto/ModerationAppealResponse.java:22` |
| HTTP body · moderación | `appealReason` | `appeal_reason` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/moderation/api/dto/CreateModerationAppealRequest.java:22` |
| HTTP body · moderación | `classifierUsed` | `classifier_used` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/moderation/api/dto/ModerationDecisionResponse.java:18` |
| HTTP body · moderación | `contextPositionsUnique` | `context_positions_unique` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/moderation/api/dto/ModerationDecisionRequest.java:73` |
| HTTP body · moderación | `decisionId` | `decision_id` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/moderation/api/dto/ModerationDecisionResponse.java:17` |
| HTTP body · moderación | `hasAppeal` | `has_appeal` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/moderation/api/dto/ModerationIncidentDetailResponse.java:46` |
| HTTP body · moderación | `idempotencyKey` | `idempotency_key` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/moderation/api/dto/ModerationDecisionRequest.java:25` |
| HTTP body · moderación | `incidentId` | `incident_id` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/moderation/api/dto/CreateModerationAppealRequest.java:16` |
| HTTP body · moderación | `knownPosition` | `known_position` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/moderation/api/dto/ContextMessageRequest.java:34` |
| HTTP body · moderación | `messagePreview` | `message_preview` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/moderation/api/dto/ModerationIncidentResponse.java:28` |
| HTTP body · moderación | `purgedAt` | `purged_at` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/moderation/api/dto/ModerationIncidentDetailResponse.java:40` |
| HTTP body · moderación | `reasonCode` | `reason_code` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/moderation/api/dto/ModerationIncidentDetailResponse.java:29` |
| HTTP body · moderación | `resolutionReason` | `resolution_reason` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/moderation/api/dto/ModerationResolutionResponse.java:17` |
| HTTP body · moderación | `resolvedAt` | `resolved_at` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/moderation/api/dto/ModerationResolutionResponse.java:18` |
| HTTP body · moderación | `resolvedBy` | `resolved_by` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/moderation/api/dto/ModerationResolutionResponse.java:16` |
| HTTP body · moderación | `senderId` | `sender_id` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/moderation/api/dto/ContextMessageRequest.java:19` |
| HTTP body · moderación | `totalElements` | `total_elements` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/moderation/api/dto/ModerationIncidentPageResponse.java:16` |
| HTTP body · moderación | `totalPages` | `total_pages` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/moderation/api/dto/ModerationIncidentPageResponse.java:17` |
| HTTP body · moderación | `userId` | `user_id` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/moderation/api/dto/ModerationAppealResponse.java:24` |

### HTTP body · presets

| Superficie | Nombre anterior | Nombre nuevo | Origen |
|---|---|---|---|
| HTTP body · presets | `authorName` | `author_name` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/preset/PresetDetailResponse.java:16` |
| HTTP body · presets | `authorUserId` | `author_user_id` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/preset/PresetDetailResponse.java:15` |
| HTTP body · presets | `customDimensions` | `custom_dimensions` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/preset/ClonedRubricResponse.java:19` |
| HTTP body · presets | `dimensionCount` | `dimension_count` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/preset/PresetSummaryResponse.java:14` |
| HTTP body · presets | `goldenSetCaseCount` | `golden_set_case_count` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/preset/PresetSummaryResponse.java:15` |
| HTTP body · presets | `goldenSetSnapshot` | `golden_set_snapshot` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/preset/PresetDetailResponse.java:20` |
| HTTP body · presets | `referenceScore` | `reference_score` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/preset/PresetAnchorResponse.java:9` |
| HTTP body · presets | `rubricKind` | `rubric_kind` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/preset/ClonedRubricResponse.java:17` |
| HTTP body · presets | `rubricSnapshot` | `rubric_snapshot` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/preset/PresetDetailResponse.java:18` |
| HTTP body · presets | `sourceGoldenSetVersionId` | `source_golden_set_version_id` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/PublishPresetRequest.java:19` |
| HTTP body · presets | `sourceRubricVersionId` | `source_rubric_version_id` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/PublishPresetRequest.java:18` |
| HTTP body · presets | `suggestedUserPrompt` | `suggested_user_prompt` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/preset/PresetDetailResponse.java:19` |
| HTTP body · presets | `userPrompt` | `user_prompt` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/preset/ClonedRubricResponse.java:18` |

### HTTP body · proveedores y credenciales

| Superficie | Nombre anterior | Nombre nuevo | Origen |
|---|---|---|---|
| HTTP body · proveedores y credenciales | `adapterVersion` | `adapter_version` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/provider/ProviderDescriptorResponse.java:11` |
| HTTP body · proveedores y credenciales | `adminTests` | `admin_tests` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/provider/UsageResponse.java:9` |
| HTTP body · proveedores y credenciales | `candidateSlot` | `candidate_slot` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/provider/DeploymentResponse.java:17` |
| HTTP body · proveedores y credenciales | `chatVerifiedAt` | `chat_verified_at` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/provider/DeploymentResponse.java:18` |
| HTTP body · proveedores y credenciales | `credentialFields` | `credential_fields` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/provider/ProviderDescriptorResponse.java:12` |
| HTTP body · proveedores y credenciales | `credentialId` | `credential_id` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/provider/DeploymentResponse.java:11` |
| HTTP body · proveedores y credenciales | `credentialName` | `credential_name` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/provider/DeploymentResponse.java:13` |
| HTTP body · proveedores y credenciales | `displayName` | `display_name` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/provider/CredentialSummaryResponse.java:12` |
| HTTP body · proveedores y credenciales | `modelDiscovery` | `model_discovery` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/provider/ProviderCapabilitiesResponse.java:8` |
| HTTP body · proveedores y credenciales | `providerFingerprint` | `provider_fingerprint` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/provider/ProviderCapabilitiesResponse.java:15` |
| HTTP body · proveedores y credenciales | `providerKey` | `provider_key` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/provider/CredentialSummaryResponse.java:11` |
| HTTP body · proveedores y credenciales | `structuredJson` | `structured_json` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/provider/ProviderCapabilitiesResponse.java:10` |
| HTTP body · proveedores y credenciales | `topK` | `top_k` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/provider/ProviderCapabilitiesResponse.java:14` |
| HTTP body · proveedores y credenciales | `topP` | `top_p` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/provider/ProviderCapabilitiesResponse.java:13` |

### HTTP body · rúbricas y overlays

| Superficie | Nombre anterior | Nombre nuevo | Origen |
|---|---|---|---|
| HTTP body · rúbricas y overlays | `baselineVersionId` | `baseline_version_id` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/ChallengeRubricOverlayController.java:116` |
| HTTP body · rúbricas y overlays | `templateOriginVersionId` | `template_origin_version_id` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/rubric/RubricVersionResponse.java:16` |
| HTTP body · rúbricas y overlays | `templateVersionId` | `template_version_id` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/RubricController.java:102` |

### HTTP body · shadow

| Superficie | Nombre anterior | Nombre nuevo | Origen |
|---|---|---|---|
| HTTP body · shadow | `baselineFinal` | `baseline_final` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/shadow/api/dto/ShadowCaseDeltaResponse.java:9` |
| HTTP body · shadow | `baselineMaeVsHuman` | `baseline_mae_vs_human` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/shadow/api/dto/ShadowSummaryResponse.java:16` |
| HTTP body · shadow | `baselineRubricVersionId` | `baseline_rubric_version_id` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/shadow/api/dto/ShadowRunResponse.java:12` |
| HTTP body · shadow | `candidateFinal` | `candidate_final` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/shadow/api/dto/ShadowCaseDeltaResponse.java:10` |
| HTTP body · shadow | `candidateMaeVsHuman` | `candidate_mae_vs_human` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/shadow/api/dto/ShadowSummaryResponse.java:17` |
| HTTP body · shadow | `candidateRubricVersionId` | `candidate_rubric_version_id` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/shadow/api/dto/ShadowRunResponse.java:13` |
| HTTP body · shadow | `comparedCases` | `compared_cases` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/shadow/api/dto/ShadowSummaryResponse.java:10` |
| HTTP body · shadow | `createdByUserId` | `created_by_user_id` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/shadow/api/dto/ShadowRunResponse.java:22` |
| HTTP body · shadow | `divergenceThreshold` | `divergence_threshold` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/shadow/api/dto/ShadowRunResponse.java:17` |
| HTTP body · shadow | `failedCases` | `failed_cases` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/shadow/api/dto/ShadowSummaryResponse.java:11` |
| HTTP body · shadow | `maxDivergence` | `max_divergence` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/shadow/api/dto/ShadowSummaryResponse.java:14` |
| HTTP body · shadow | `mostDivergent` | `most_divergent` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/shadow/api/dto/ShadowSummaryResponse.java:18` |
| HTTP body · shadow | `sampleSize` | `sample_size` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/shadow/api/dto/ShadowRunResponse.java:16` |
| HTTP body · shadow | `shareOverThreshold` | `share_over_threshold` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/shadow/api/dto/ShadowSummaryResponse.java:15` |
| HTTP body · shadow | `sourceRef` | `source_ref` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/shadow/api/dto/ShadowCaseDeltaResponse.java:8` |
| HTTP body · shadow | `totalCases` | `total_cases` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/shadow/api/dto/ShadowSummaryResponse.java:9` |

### HTTP body · skills del evaluador

| Superficie | Nombre anterior | Nombre nuevo | Origen |
|---|---|---|---|
| HTTP body · skills del evaluador | `activeSkillKeys` | `active_skill_keys` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/EvaluatorSkillsController.java:118` |
| HTTP body · skills del evaluador | `isActive` | `is_active` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/EvaluatorSkillsController.java:114` |
| HTTP body · skills del evaluador | `skillKey` | `skill_key` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/EvaluatorSkillsController.java:113` |
| HTTP body · skills del evaluador | `toolType` | `tool_type` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/EvaluatorSkillsController.java:114` |

### HTTP body · tutor y conversaciones

| Superficie | Nombre anterior | Nombre nuevo | Origen |
|---|---|---|---|
| HTTP body · tutor y conversaciones | `attemptId` | `attempt_id` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/ConversationController.java:172` |
| HTTP body · tutor y conversaciones | `challengeId` | `challenge_id` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/ConversationController.java:163` |
| HTTP body · tutor y conversaciones | `conversationId` | `conversation_id` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/tutor/MessageResponse.java:12` |
| HTTP body · tutor y conversaciones | `courseCohortId` | `course_cohort_id` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/ConversationController.java:161` |
| HTTP body · tutor y conversaciones | `expectedSolution` | `expected_solution` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/TutorInteractionController.java:111` |
| HTTP body · tutor y conversaciones | `latenciaMs` | `latencia_ms` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/tutor/MessageResponse.java:21` |
| HTTP body · tutor y conversaciones | `learnerId` | `learner_id` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/tutor/ConversationResponse.java:13` |
| HTTP body · tutor y conversaciones | `motivoIncidente` | `motivo_incidente` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/tutor/MessageResponse.java:22` |
| HTTP body · tutor y conversaciones | `promptVersion` | `prompt_version` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/tutor/MessageResponse.java:20` |
| HTTP body · tutor y conversaciones | `riskLevel` | `risk_level` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/TutorInteractionController.java:110` |
| HTTP body · tutor y conversaciones | `traceId` | `trace_id` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/dto/tutor/MessageResponse.java:17` |

## 5. Ejemplo de contrato — preguntas teóricas (Tema 04)

El ejemplo `app/src/test/resources/contract-example/theory-question-set.example.json` (U31) y su
documento [`ejemplo-contrato-preguntas-teoricas-tema-04.md`](../../01-vision-alcance-y-entrega/03-entregas/ejemplo-contrato-preguntas-teoricas-tema-04.md)
viajan en `snake_case`. Claves propias del sobre (las demás ya figuran en §4, superficie «generador»):

| Superficie | Nombre anterior | Nombre nuevo | Origen |
|---|---|---|---|
| ejemplo Tema 04 | `contractVersion` | `contract_version` | `app/src/test/resources/contract-example/theory-question-set.example.json:2` |
| ejemplo Tema 04 | `evaluationId` | `evaluation_id` | `app/src/test/resources/contract-example/theory-question-set.example.json:3` |
| ejemplo Tema 04 | `questionId` | `question_id` | `app/src/test/resources/contract-example/theory-question-set.example.json:11` |

Los valores de enum (`MULTIPLE_CHOICE`, `TRUE_FALSE`, `EASY`…) no cambian. Excepción documentada: en el generador, `SINGLE_WORD` pasa a `SHORT_ANSWER` y `ESSAY` a `OPEN_ANSWER` (ver [`unificacion-tipos-generador.md`](unificacion-tipos-generador.md)).

## 6. Puntos ciegos renombrados a mano (Map / SSE)

La guía automática no ve `Map`, `ObjectNode`/`JsonNode`, SSE ni las extensiones de `ProblemDetail`;
estos se renombraron en el origen y se fijan con pruebas de claves exactas:

| Superficie | Nombre anterior | Nombre nuevo | Origen |
|---|---|---|---|
| Map · gateway | `receivedHeaders` | `received_headers` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/GatewayDiagnosticsController.java` |
| Map · JWKS | `updatedAt` | `updated_at` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/JwksStatusController.java` |
| SSE · modelo activo | `credentialId`/`providerKey`/`credentialName`/`modelId`/`createdAt`/`candidateSlot`/`chatVerifiedAt` | `credential_id`/`provider_key`/`credential_name`/`model_id`/`created_at`/`candidate_slot`/`chat_verified_at` | `app/src/main/java/ar/edu/utn/frc/tup/piv/llm/adapter/in/web/ProviderCredentialController.java` (evento `active-model`) |
| problem+json | `requestId`/`retryAfter` | `request_id`/`retry_after` | ver §2 |

## 7. Claves que NO cambian

- **Valores de enum:** `DRAFT`, `APPROVED`, `ALLOW`, `BLOCK`, `PENDING`, `BAJA`, `MEDIA`, `ALTA`,
  `MULTIPLE_CHOICE`, `TRUE_FALSE`, `EASY`, `MEDIUM`, `HARD`, `AUTONOMY`… (los tipos del generador `SINGLE_WORD` y `ESSAY` se renombran a `SHORT_ANSWER` y `OPEN_ANSWER`: ver [`unificacion-tipos-generador.md`](unificacion-tipos-generador.md))
- **Claves que son DATO:** `challengeContext` (decisión del usuario, exenta en la guía), `transcript`,
  `metadata`, `configuration`, `secrets`, `capabilities`, y las claves de `Map` que elige el
  usuario/adaptador (p. ej. tipos de incidente `BLOCK_CONFIRMED`).
- **Headers y path params:** `X-Request-Id`, `traceparent`, `Idempotency-Key`, `If-Match`,
  `{courseId}`, `{challengeId}`, `{id}`, `{versionId}`.
- **Nombres de schemas, `operationId` y `$ref`** del OpenAPI: idénticos.
- **Clientes salientes a terceros** (Groq, OpenAI, Anthropic, Gemini, YouTube) y **prompts al LLM**.

## 8. Eventos Kafka — moderación y sobre migrados

Esta ronda fue solo HTTP. Los **payloads de los eventos de moderación** (`MODERATION_DECISION_RESOLVED`,
`MODERATION_DECISION_EXPIRED`) pasaron a `snake_case` en el contrato 3.0.0 de moderación
(`message_id`, `decision_id`, `resolved_at`, `expired_at`), por regla de proyecto. Desde el AsyncAPI 9.0.0 el **sobre de 6 campos que publica llm-service** también va en `snake_case`
(`event_id`, `event_type`, `event_version`, `timestamp`, `producer`, `payload`; contratos-kafka v8). Los valores de
`event_type` siguen en MAYÚSCULAS y `event_version` en 1. Siguen en `camelCase` los headers del mensaje
(`eventId`, `eventType`), el payload del resto de los eventos de `llm.events`, el sobre y el payload de los
eventos que llm-service consume (hasta que el consumidor migre, en otra rama) y el `POST` saliente a
`notifications-service` (`ModerationNotificationClient`), hasta una ronda futura. Detalle en
`docs/contracts/llm-service.asyncapi.yaml` (9.0.0).

## 9. Cómo se mantiene

Esta adenda es un documento derivado: la fuente técnica única de campos y tipos sigue siendo el
OpenAPI ya migrado (`docs/contracts/llm-service.openapi.yaml` 3.0.0 y
`docs/contracts/llm-service-v1-moderacion.openapi.yaml` 3.0.0) y el código de los DTO de frontera.
Ante una diferencia, manda el YAML/código y esta tabla se corrige en el mismo cambio.
