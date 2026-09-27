# Checklist PMD pendiente

Estado tomado de `app/target/pmd.xml` tras la última ejecución con Java 21: **0 hallazgos**.
No modificar reglas ni agregar supresiones; marcar un ítem solamente después de ejecutar PMD.

## Progreso verificado

- [x] Checkstyle ejecutado sin hallazgos después del último lote.
- [x] Reordenados los campos y añadida la documentación requerida en
  `EvaluatorModelEvents`, `InputGuard`, `ModelResponseSchema`,
  `OutputAntiLeakGuard` y `TextChunker`.
- [x] Resueltos los constructores configurables de este lote, sin cambiar la
  configuración de PMD: `ApiExceptionHandler`, `RequestCorrelationFilter`,
  `MentionSenderValidator`, `FakeEmbeddingAdapter`,
  `CalibrationInferencePolicy`, `CalibrationMigrationConfirmation`,
  `RagQueryGuardrail`, `GatewayProperties`, `GatewayIdentityFilter`,
  `AgentSelfMentionSanitizer`, `PdfDiagramDetectionAdapter` y
  `TextNormalizationPipeline`.
- [x] `ModerationRetentionPolicy` rediseñada como objeto inmutable agrupado;
  eliminado su `CommentSize` y los literales condicionales asociados.
- [x] `CalibrationCaseResultRepository` rediseñado con objetos de valor
  agrupados; eliminado su `CommentSize`.
- [x] `ShadowEvaluationRunner` devuelve `Optional` donde no hay resultado;
  eliminado el retorno nulo reportado por PMD.
- [x] Corregida la asignación dentro de la condición de
  `ProfanityDetector`.
- [x] Corregidos los literales condicionales, comparaciones y conversión de
  locale en `ModerationCourseAuthorization`, `ModerationRetentionPolicy`,
  `ProfanityDetector` y `SpamDetector`.
- [x] Corregidos `PreserveStackTrace`, `LooseCoupling`, `UseProperClassLoader`,
  `NullAssignment` y `UnusedAssignment` sin alterar contratos ni reglas.
- [x] Reordenados los campos estáticos e inyectados de
  `AgentSelfMentionSanitizer` y `TextNormalizationPipeline`.
- [x] Sustituidas concatenaciones y `append` consecutivos por construcción
  encadenada de texto en `PdfDiagramDetectionAdapter` (10 hallazgos PMD).
- [x] Extraídos colaboradores para `GatewayExecutor`, `PdfDiagramDetectionAdapter`,
  `ModerationCourseAuthorization`, `RealCalibrationExecutor` y
  `ShadowRunService`; PMD ya no reporta sus reglas estructurales.
- [x] Suite completa del reactor: 1157 tests, 0 fallas, 0 errores y 4 omitidos.
- [x] Cobertura JaCoCo de instrucciones: 95,2% (37.209 cubiertas / 39.076).
- [x] Eliminado el `CommentSize` del constructor interno de
  `ModerationRetentionPolicy` sin cambiar su contrato JSON.
- [x] Eliminado el `CommentSize` de un método privado de
  `PdfDiagramDetectionAdapter` sin modificar su comportamiento.
- [x] Compactado el Javadoc de `IdempotencyRepository`, conservando todos los
  `@param` y `@return` exigidos por Checkstyle.
- [x] Rediseñado `ModerationAppealResponse` con grupos `Identity`, `Details` y
  `Audit`, manteniendo los nombres JSON del contrato HTTP.
- [x] Rediseñado `ModerationDecisionResponse` con grupos `Classification` y
  `Outcome`, manteniendo `@JsonInclude` y los nombres JSON del contrato HTTP.
- [x] Rediseñado `ModerationIncidentResponse` agrupando identidad, detección y
  estado, manteniendo los nombres JSON del contrato HTTP.
- [x] Rediseñado `ModerationIncidentDetailResponse` agrupando identidad,
  clasificación, contenido y apelación, manteniendo los nombres JSON.
- [x] Renombrado el campo interno `content` a `contentData` en el DTO de
  detalle para evitar colisión PMD, conservando el accessor JSON `content()`.
- [x] Rediseñado `ModerationIncidentSummary` con grupos `Identity`, `Appeal` y
  `PreviewSource`; se conservaron los accessors planos y el preview seguro.
- [x] Compactado el Javadoc de `ShadowRunService.enqueue`, retirando `@throws`
  no exigidos por Checkstyle para cumplir `CommentSize`.
- [x] Agrupados los datos de mensaje de `ModerationResolutionDomainEvent` en
  `MessageContext`, manteniendo getters y el envelope Kafka sin cambios.
- [x] Agrupados los datos específicos de `ModerationIncident.ofBlock` en
  `BlockDetails`, manteniendo `IncidentContext` y la semántica de bloqueo.
- [x] Rediseñado el evento interno `ScoreCalculated` con `AttemptIdentity` y
  `ScoreDetails`, conservando sus accessors planos y el payload publicado.
- [x] Agrupada la solicitud de `GoldenSetImportRepository.create` en
  `CreateRequest`, manteniendo la SQL, la idempotencia y el anonimizado.
- [x] Agrupado el comando de `GoldenSetImportService.create` en `CreateRequest`,
  manteniendo la validación, el anonimizado y el contrato HTTP.
- [x] Agrupado el pedido de `CalibrationRunService.enqueue` en `EnqueueRequest`,
  conservando el target, snapshots, auditoría y validación del golden set.
- [x] Agrupadas las solicitudes de `ChallengeRubricOverlayService` en
  `CreateDraftRequest` y `AutosaveRequest`, manteniendo la autorización y el contrato HTTP.
- [x] Compactados los Javadocs de `ConversationService.appendMessage`,
  `CourseGoldenSetService.updateCase` y los records de auditoría de
  `CalibrationRunRepository`, manteniendo todos los tags exigidos por Checkstyle.
- [x] Agrupada la creación de conversaciones en `ConversationService.CreateRequest`
  con `ConversationIdentity`, manteniendo el contrato HTTP y la idempotencia.
- [x] Compactado el Javadoc de `CalibrationRunRepository.createStability`,
  conservando los parámetros y el retorno exigidos por Checkstyle.
- [x] Compactados los Javadocs de `RagIngestionService.upload` y
  `RubricDraftService.autosave`, sin cambiar validaciones ni contratos.
- [x] Agrupado `GatewayUsageLog.CallOutcome` en identidad y métricas,
  manteniendo el registro de costos, latencias y resultados.
- [x] Agrupados `GatewayUsageLog.CallRecord` y `Summary` en identidad/métricas,
  conservando accessors planos y la forma JSON del gateway mediante `@JsonUnwrapped`.
- [x] Agrupada `RagChatService.Response` en `Answer`, `Usage` y `Sources`,
  conservando accessors planos y la respuesta JSON del contrato RAG.
- [x] Compactado el Javadoc del constructor de conveniencia de
  `RealCalibrationExecutor`, conservando todos los parámetros requeridos.
- [x] Compactado el Javadoc del constructor de conveniencia de
  `AgentMentionService`, conservando todos los parámetros requeridos.
- [x] Agrupado `GatewayExecutor.Spec` en destino, ejecución y política de
  fallos, manteniendo accessors planos y el flujo de reintentos/timeout.
- [x] Agrupado `EventOutboxRepository.OutboxRow` en identidad, metadatos y
  entrega, manteniendo accessors planos y la publicación Kafka.
- [x] Agrupado `ShadowRun` en identidad, configuración, muestreo y estado,
  manteniendo accessors planos, JSON compatible y los flujos de persistencia.
- [x] Agrupado `Conversation` en identidad y detalles, manteniendo accessors
  planos, JSON compatible y el repositorio JDBC.
- [x] Agrupado `TutorInteractionController.Request` en identidad, contenido y
  seguridad, manteniendo accessors planos y el JSON del endpoint.
- [x] Agrupado `TutorInteractionService.Request` en identidad, contenido y
  seguridad, manteniendo accessors planos y la idempotencia del servicio.
- [x] Agrupado `RagDocument` en identidad, metadatos y ciclo de vida,
  manteniendo accessors planos, JSON compatible y los adaptadores RAG.
- [x] Agrupado el ciclo de vida de `ModerationIncident`, manteniendo el
  estado de purga/resolución y los repositorios existentes.
- [x] Agrupado el ciclo de vida de `ModerationIncidentEntity`, manteniendo el
  mapeo JPA y la conversión del repositorio.
- [x] Agrupado el ciclo de vida de `ModerationAppealEntity`, manteniendo el
  mapeo JPA y la conversión del repositorio.
- [x] Agrupada la auditoría de `ModerationRetentionPolicyEntity`, manteniendo
  el mapeo JPA, la actualización optimista y los repositorios existentes.
- [x] Agrupada la auditoría temporal de `ModerationAppeal`, manteniendo sus
  invariantes, repositorio y contratos de API.
- [x] `ChallengeRubricOverlayController` mantiene el endpoint de autosave y
  elimina el `CommentSize` sin alterar su mapeo HTTP.
- [x] `ModerationResilienceConfig` recibe la configuración del circuito por
  constructor, manteniendo los valores y beans publicados.
- [x] `FakeEmbeddingAdapter` devuelve un vector vacío para texto blanco; la
  validación posterior continúa rechazando dimensiones inválidas.
- [x] `ScoreCalculated` es un `record` serializable con `@JsonUnwrapped`,
  preservando el payload plano de `SCORE_CALCULATED` en Kafka.
- [x] Restaurada la compatibilidad JSON de `CalibrationRunRepository.Run` y
  `ProviderCredentialRepository` después de agrupar sus datos en records,
  manteniendo los identificadores y estados planos de los contratos.

## Documentación — resuelta

- [x] Web, persistencia, servicios, agente/gateway, dominio/RAG, mensajería,
  moderación y shadow sin `CommentSize` pendientes.

## Constructores y orden de campos — 41

- [x] Reordenar campos en EvaluatorModelEvents (1), InputGuard (9), ModelResponseSchema (5), OutputAntiLeakGuard (6) y TextChunker (8).
- [x] Resolver `AtLeastOneConstructor`: ApiExceptionHandler, RequestCorrelationFilter, MentionSenderValidator, FakeEmbeddingAdapter, CalibrationInferencePolicy, CalibrationMigrationConfirmation, RagQueryGuardrail, GatewayProperties, GatewayIdentityFilter, AgentSelfMentionSanitizer, PdfDiagramDetectionAdapter y TextNormalizationPipeline.
- [x] Añadir Javadoc de los campos de instancia nuevos: InputGuard, ModelResponseSchema y OutputAntiLeakGuard (`CommentRequired`).

## Refactors estructurales — 7

- [x] Dividir `GatewayExecutor.run` y evitar crear outcomes dentro del loop.
- [x] Extraer detección, contexto textual y Mermaid de `PdfDiagramDetectionAdapter`.
- [x] Extraer autorización/normalización de `ModerationCourseAuthorization`.
- [x] Separar coordinación de `RealCalibrationExecutor`.
- [x] Dividir `ShadowRunService.enqueue`.

## Reglas puntuales — 45

- [x] `PdfDiagramDetectionAdapter`: `CommentSize` restante (1).
- [x] `ModerationCourseAuthorization`: `UseLocaleWithCaseConversions`, `LiteralsFirstInComparisons` (6), `AvoidLiteralsInIfCondition` (2).
- [x] `ProfanityDetector` y `SpamDetector`: `AvoidLiteralsInIfCondition` (2).
- [x] `ModerationIncidentSummary` y `ModerationAppeal`: `NullAssignment` (2).
- [x] `ContextualClassificationResult`: `UnusedAssignment` (2).
- [x] `ProfanityDetector`: classloader (1).
- [x] `GatewayExecutor`: preservar causa de excepción (1).
- [x] `QuotaExceededException`: usar interfaz en lugar de implementación concreta (1).
- [x] `FakeEmbeddingAdapter`: `ReturnEmptyCollectionRatherThanNull`, usando
  vector vacío para texto no vectorizable y manteniendo el rechazo posterior
  por dimensión inválida.

## Cierre

- [x] `JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./mvnw -pl app checkstyle:check pmd:check -DskipTests` sin hallazgos (Checkstyle 0; PMD 0).
- [x] `TESTCONTAINERS_RYUK_DISABLED=true JAVA_HOME=/opt/homebrew/opt/openjdk@21 ./mvnw -pl app verify`
  ejecutado con éxito: 1158 unit tests (3 omitidos), 109 pruebas de integración,
  Checkstyle 0, PMD 0 y JaCoCo cumple todos los umbrales.
- [x] Corregidos los flujos de integración afectados por la agrupación de records:
  calibración, credenciales, plataforma y publicación Kafka de `SCORE_CALCULATED`.
- [x] Agregada cobertura focalizada para los value objects del dominio RAG,
  manteniendo el umbral mínimo del 90% sin modificar JaCoCo.
