# Robustez integral — recorridos F01–F29

## Alcance y lectura de evidencia

Base: `0a5f8a36249b874abbaf4549dd305f2ba4ad18ae`, posterior a Créditos #286.
Se integró `develop` hasta `67d23ebf1` antes de cerrar el gate; sus migraciones
V182–V183 se conservan y el claim RAG corresponde a V185 (V184 quedó para las funciones AGENT y GENERATOR por curso de develop).
Este incremento no introduce pagadores, wallet, tarifas, permisos ni activación económica.
Los escenarios de cada fila son independientes: aprobar uno no acredita los demás.

La fuente del resultado es el XML **de la ejecución**, no la presencia de una clase.
Después del gate limpio, ejecutar desde la raíz:

```powershell
.\scripts\qa\gateway-flow-evidence.ps1 -ExpectedHead '<HEAD validado>' -GateStartedAt '<inicio UTC del gate>'
```

El JSON contiene cada método ejecutado, resultado y reporte Surefire/Failsafe, agrupados por
recorrido. Los omitidos y faltantes no se convierten en aprobado. Esa selección no acredita
una cobertura exhaustiva de caminos ni una E2E desplegada. El informe de entrega debe
adjuntar HEAD, inicio, comandos, conteos, omisiones y resultados efectivos. Los reportes de
una tanda focalizada previa no acreditan el HEAD final.

Estados: **ejecutado/aprobado** solo con reporte del escenario; **no aplicable** cuando el
recorrido no invoca IA o no admite ese pagador; **bloqueado** para dependencias externas no
disponibles. Hasta ejecutar el gate final, los escenarios no ejecutados figuran pendientes.

## Arquitectura y fronteras

```mermaid
flowchart TD
  E[REST / evento / job] --> A[Identidad, cohorte, pertenencia y validación]
  A --> I[Idempotencia o claim durable: transacción corta]
  I --> P[Preparación y selección autorizada por función/cohorte]
  P --> B{Operación imputable al alumno}
  B -->|sí, ENFORCE| R[Reserva y autorización atómica canónica]
  B -->|institucional / personal / OFF| G[Gateway: política vigente]
  R --> G
  G --> C[Credencial/revisión, breaker, candidatos y cotización]
  C --> V[Intento físico sin transacción del consumidor]
  V --> L[Hecho físico y liquidación/refinamiento canónico]
  L --> F[Persistencia del resultado con fencing: transacción corta]
  F --> O[Outbox y estado juntos cuando el flujo publica eventos]
  O --> S[Respuesta HTTP / estado consultable / relay Kafka]
```

El Gateway puede reintentar o cambiar candidato según su política existente. No se atribuyen
todos los costos al ganador: cada intento expuesto conserva su hecho y evidencia. Ni una
respuesta HTTP fallida ni el rollback del resultado de negocio eliminan un cargo físico ya
registrado. Costo desconocido no equivale a cero.

```mermaid
sequenceDiagram
  participant K as Kafka o scheduler
  participant W as Consumidor/worker
  participant D as PostgreSQL propio
  participant G as AI Gateway
  participant X as Proveedor controlado/real
  K->>W: evento o trabajo con correlación
  W->>D: claim corto, identidad y generación/lease
  D-->>W: permiso confirmado
  W->>G: invocación sin transacción del consumidor
  G->>D: autorización física/económica canónica
  G->>X: despacho
  X-->>G: respuesta o evidencia incierta
  G->>D: hecho físico y liquidación conocida/pendiente
  G-->>W: resultado o fallo clasificado
  W->>D: comprobar lease/generación y guardar resultado + outbox
  alt permiso vencido o reemplazado
    D-->>W: rechazar escritura del worker viejo
  else vigente
    D-->>W: commit corto
    W-->>K: finalizar procesamiento
  end
```

## Matriz de recorridos y escenarios relevantes

Abreviaturas: **S** alumno/cohorte con ledger individual si corresponde; **I** curso/plataforma;
**P** key personal bajo #265; **G** Gateway; **L** no hay despacho externo en ese camino.
Retry/failover no aplicable a un GET, una corrección manual o un relay de eventos.

| ID / dominio | Entrada y aplicación real | Actor, autorización y pagador | Persistencia, salida y errores relevantes | Escenarios de prueba seleccionados |
|---|---|---|---|---|
| F01 tutor | REST, `TutorController` → `TutorService` | Identidad propia/M2M, Courses, S | Conversación, solicitudes y hechos; 200 o error económico/controlado. Admisión antes de IA. | `TutorEconomicBudgetIT.completeTutorChargesClassifierRetrievalAndAnswerReplaysBlocksAndResumesAfterTopUp`: consumo completo, replay, rechazo y recarga. |
| F02 tutor/RAG | Clasificador y retrieval del Tutor | Misma cuenta S, operaciones hijas diferentes | Embeddings y generación separadas; contexto restaurado; G por cohorte | Mismo escenario completo y `enforceKeepsTheLocalEmbeddingFactButOnlySettlesExternalClassifierAndAnswer`: local no facturable y costos externos. |
| F03 tutor personal | `PersonalTutorAttempt` y fallback | P fuera del cargo estudiantil; auxiliares/fallback del sistema S | Registro USER distinto del débito. No despachar fallback sin capacidad/precio | `TutorEconomicBudgetIT.personalTutorWithUnknownPriceDoesNotRequireTheSystemAnswerPriceOrDebitItsCost`, `personalFailureOnlyAuthorizesTheSystemFallbackIfTheCanonicalAccountCanAffordIt` parametrizados. |
| F04 rag chat | `/rag/chat`, `RagChatService`, `RagEconomicGate` | Estudiante M2M confiable/membresía/propiedad; docente institucional | Conversación y replay; 200 abstención válida, 403, 429, 503. G | `TutorEconomicBudgetIT.ragHttpChargesEmbeddingToTheStudentAndReplaysWithoutAnotherPhysicalAttempt`, `ragHttpRejectsForeignInactiveAndUnfundedStudentsBeforeDispatch`, `ragTeacherRemainsInstitutionalAndCoursesFailureDoesNotExposeAnyStudentData`. |
| F05 rag local / sin IA | Modalidad local/no-AI y guards de curso | Se conserva autorización; L externo | Sin inventar tarifa o cargo. No extender gratuidad a ONNX remoto | `RagReindexServiceNoAiTest`, `RagModalityTest`, `TutorEconomicBudgetIT.courseWithoutAiShortCircuitsBeforeCreditReservationOrDispatchEvenWithEnforcement`. Fallo de proveedor externo no aplicable al camino puramente local. |
| F06 agent HTTP | `AgentMentionController` → `ProtectedMentionExecutor` | Identidad antes de replay, Courses, claim propio, S/I según política | Fencing/idempotencia; búsqueda y respuesta comparten cuenta, no intento físico | `TutorEconomicBudgetIT.agentAuthenticatesBeforeReplayAndInsufficientBalanceStopsBeforeEmbedding`, `AgentMentionControllerIT`, pruebas de claim protegido. |
| F07 agent eventos | `AgentMentionListener`, Chat/Community | Envelope/productor/correlación, actor delegado, S/I según origen | Resolución fuera de TX; marcador + outbox atómicos; reason_code opcional. Fallo durable se reentrega | `AgentChatForumIT`, `AgentMentionTransactionIT` (proxy sin TX, fallo outbox/rollback/reentrega), `AgentMentionEventServiceTest` (saldo ≠ cuota ≠ precio). |
| F08 rag upload | REST → `RagIngestionService.upload` | Guard docente/M2M de ingesta, cohorte, I | Claim antes de extracción/IA; documento/páginas/calidad/chunks/replay en commit final. 422 inválido; incertidumbre conserva claim | `RagUploadTransactionIT`: no TX durante embeddings, replay, rollback total tras fallo de indexación; `RagIngestionServiceBranchesTest`: formato/diagramas/errores. |
| F09 rag materiales | Evento → cola → `RagIngestionJobWorker` → `RagMaterialIndexer` | Productor/contrato Cursos, cohorte, I | Generación monotónica, heartbeat propio; persistencia con fencing, resultado + outbox. Diferido NO_AI, FAILED o DLQ | `RagIngestionJobRepositoryIT.reclaimedGenerationFencesOldIndexingHeartbeatAndFinalization`, `RagIngestionIdempotencyIT`, `RagIngestionJobWorkerTest`: causas permanentes/transitorias y reporte. |
| F10 rag reindex | Worker → `RagReindexService`, `JdbcRagReindexStore` | Job interno I | V185 token/expiración. Embedding fuera de TX; CAS contenido/modelo/documento/lease; release solo propio | `RagReindexFencingIT`: exclusión de claims, vencimiento, contenido/modelo/baja, frontera; `RagReindexIT` regresión y dimensionado. |
| F11 rag visual | Diagramas, tablas, OCR, embeddings | Hereda cohorte; I en ingesta, no cargar al alumno | Calidad y evidencia parcial; material inválido o extracción fallida según contrato | `RagVisualIndexer*`, `RagIngestionServiceBranchesTest.recognizedDiagramsAreAppendedAsExtraChunksWithMermaid`; OCR/binarios externos solo donde el entorno lo permita. |
| F12 evaluator | ATTEMPT_CLOSED → `PracticeAttemptClosedListener` → `AttemptEvaluationService` | Envelope, desafío/calibración, I | Claim durable; inferencia fuera TX; nota/cola/outbox con lease. SCORE_CALCULATED/DEFERRED/NOT_EVALUATED | `AttemptClosedEvaluationFlowIT`, `EvaluationExecutionIT`: concurrencia, vencimiento, otro propietario, rollback y replay; `EvaluatorConsumptionAttributionIT`. |
| F13 evaluator retry | `DeferredEvaluationRetryWorker` | Lease de cola vigente; I | Courses/modelo fuera TX; escritura con token; diferimiento, calibración o agotamiento existentes | `DeferredRetryCalibrationGateIT`, `EvaluatorDownRecoveryIT`, `CourseBudgetDeferralIT`: sin calibración, ya resuelto, recuperación, bolsa/OFF. |
| F14 open_answer_grader | Corrección y búsqueda de enunciados | Servicio delegado/contrato académico, I | Sin wallet estudiantil; faltas de modelo/evidencia siguen fallback/revisión existentes | `OpenAnswerCorrectionAiIT`, `OpenAnswerCorrectionFallbackIT`, `OpenAnswerStatementSearchIT`, `OpenAnswerEmbeddingBudgetIT`: IA/fallback/búsqueda/capacidad. |
| F15 practical_grader | `/inferences`, worker y polling | M2M/scope/cohorte, I | Estado durable y idempotencia. WAITING, COMPLETED, FAILED, OUTCOME_UNKNOWN; no reenviar lo ambiguo. Error transitorio HTTP del proveedor (5xx, 408, 429): WAITING y reintento cada 60 s hasta `provider-retry-window` (PT25M desde la aceptación), luego FAILED/PROVIDER_ERROR antes de volver a despachar; los cortes o fallas sin evidencia HTTP quedan OUTCOME_UNKNOWN con reserva retenida, incluso con key personal; un 4xx del pedido falla en el acto ([registro 2026-11-03](../../../registro/2026-11-03-g03-inferencia-reintento-error-proveedor.md)) | `PracticalInferenceIT`: éxito/replay, cuerpo distinto, salida inválida, dependencias, timeout ambiguo, cancelación y privacidad; `InferenceExceptionHandlerTest` formato y status. |
| F16 generator | REST de generación → jobs → `GatewayQuestionModel` | Autorización de curso y cuota existente, I/P según política | Selección por cohorte corregida, sin cambiar prioridad personal o categoría de failover | `GatewayQuestionModelTest`, `GatewayQuestionModelPersonalKeyTest`, `GenerationRequestIT`, `GenerationJobRunnerTest`: asignación de curso/principal/respaldo y estados de generación. |
| F17 authoring | Copiloto y asistente de prompt | M2M o docente autorizado según API, I | Operación durable/resultado validado; sin modificar authoring de otras ramas | `AuthoringWorkflowIT`, `AuthoringCourseAiGateIT`, pruebas `EvaluationPromptDraft*`. |
| F18 evaluator manual | Apelación/corrección | Alumno propio o docente can_write, sin proveedor | Historial append-only y corrección; retry de IA/precio no aplicables | `EvaluationAppealCorrectionIT`: acceso, doble resolución, correcciones concurrentes, eventos y conservación del original. |
| F19 moderation síncrona | Clasificador/moderación | Contrato de servicio y cohorte, I | No bloquear seguridad por saldo S; alternativa y categorías existentes | `ModerationResilienceIT`, `GatewayModerationClassifierTest`: disponibilidad, reglas y proveedor. |
| F20 moderation diferida | Cola/batch/remoderación | Workers institucionales I | Estado/reintento/revisión, no saldo individual | `ModerationQueueRecoveryIT`, `ModerationRemoderation*`: recuperación, sin IA y repetición. |
| F21 calibración actual | Cola → `CalibrationRunWorker` | Profesor/ADMIN y autoridad de cohorte, I | Run, grupos/leases, métricas y outbox; no cambiar Golden Set institucional concurrente | `CalibrationFlowIT`, `CalibrationPhysicalAccountingIT`: activación, salida inválida, proveedor y atribución física. |
| F22 calibración histórica | `CalibrationEvaluationRunner` | Compatibilidad interna I | Se elimina TX que envolvía IA; no es el worker actual ni se acredita por pruebas de F21 | `CalibrationEvaluationRunnerTest`; el uso operativo real de este runner debe identificarse por configuración, no inferirse de su clase. |
| F23 verificación/recalibración | Jobs y acciones administrativas | Autoridad vigente, I; muchas fases sin IA | Estado, notificaciones, outbox; nada de permisos nuevos | `CalibrationVerificationFlowIT`, `CalibrationActivationOutboxIT`, `ManualVerificationRequestServiceTest`. |
| F24 shadow | `ShadowEvaluationRunner` | Plataforma explícita; nunca S | Scope restaurado, sin otra reserva de corrida ni modificación de nota | `ShadowEvaluationRunnerTest`, `ShadowEvaluationRunnerAiDisabledTest`: atribución/restauración y NO_AI. |
| F25 platform benchmark | `/admin/rag/benchmark/runs` → `RagBenchmarkAdmission` | ADMIN, plataforma | Claim antes de embeddings, huella de cohorte/política/modalidad; resultado + replay juntos; incertidumbre pendiente | `RagBenchmarkAdmissionIT`: replay, otra cohorte, concurrencia y fallo después de despacho; `RagBenchmarkBddIT`. |
| F26 administración | Prueba credencial/modelo y discovery | ADMIN/docente según recurso, no abrir rutas ADMIN | USER/COURSE/GLOBAL, Vault/revisión/breaker, disponibilidad económica; prueba explícita para reapertura | `CredentialFlowIT`, `CredentialEconomicAvailabilityTest`, suites de configuración y revisión. E2E Vault/credencial real pendiente. |
| F27 economía recovery | Worker de recuperación/refinamiento | Plataforma, ledger canónico | No redispatch de exposición incierta; release únicamente demostrado; ajustes una vez | `EconomicLedgerIT`, `ProviderCost*IT`, suites de recuperación: locks, exposición, fencing y deuda. |
| F28 consumos/créditos | GET por STUDENT/PROFESSOR/ADMIN | Identidad propia/Courses/rol/auditoría | Snapshot de lectura; costo físico distinto de cargo. GET sin creación ni débitos | `CreditConsumptionControllerIT`, reportes docentes; no ejecutar modelos para una consulta. |
| F29 relay/notificaciones | `EventOutboxRelay`, jobs de aviso | Plataforma, sin IA | Entrega al menos una vez, headers, retries, deduplicación del consumidor | `EventOutboxKafkaFlowIT`, `NotificationKafkaRecoveryIT`: Kafka de Testcontainers, no broker productivo. |

`personalized_challenge` está registrado pero no se inventa un consumidor productivo. Los
dominios efectivos restantes incluyen `tutor`, `agent`, `evaluator`, `rag`, `moderation`,
`generator`, `authoring`, `open_answer_grader`, `practical_grader`, `platform`, `unattributed`.
Los reportes no usan esta enumeración documental como allowlist de datos.

## Defectos y causas raíz

| ID / prioridad | Observado antes | Corrección y comprobación |
|---|---|---|
| TX-AGENT / P1 | Proxy del listener abría TX durante resolución; regresión PostgreSQL falló esperando false | Resolución fuera; dedupe/outbox bajo advisory lock corto. Prueba reproducida y prueba de rollback final. |
| TX-EVAL / P1 | Listener/retry envolvían proveedor y efectos con TX del consumidor | `EvaluationExecution` usa cola existente para claim inicial/lease, no REQUIRES_NEW. Nota/outbox/estado se confirman con propietario vigente. |
| CLAIM-REINDEX / P1 | Lock SKIP LOCKED no sobrevive al commit previo al modelo; worker viejo podía actualizar | V185 persistente, renovación acotada, CAS y release propios; nunca sostener row lock durante IA. |
| CLAIM-MATERIAL / P1 | RUNNING y heartbeat por id no acreditaban propietario tras recuperación | `next_attempt_at` existente es generación estrictamente creciente al claim; heartbeat no la cambia. Finalización y publicación verifican generación. No otra migración. |
| UPLOAD-PHASES / P1 | Transacción de subida envolvía embeddings; compensación no demostraba atomicidad | Claim corto, preparación/IA fuera, persistencia final conjunta; fallo revierte fuente y conserva incertidumbre. |
| BENCH-IDEMPOTENCY / P2 | Solo se deduplicaba resultado después de haber pagado el cálculo | Reserva del registro existente antes del cálculo; hash completo, namespace por actor y replay durable. |
| GENERATOR-COHORT / P2 | Búsqueda global ignoraba cadena del curso | Resolución por función y `AiCallScope.courseCohortId`, sin reordenar cadena válida. |
| PROVIDER-ERROR / P2 | 429 externo podía verse como validación y detail heredaba mensaje crudo | 503 de capacidad, códigos públicos acotados, mensajes seguros; no cambia retry/failover. |
| INFERENCE-PROBLEM / P2 | Advice específico omitía campos comunes y convertía RSE ajenos a auth en 401 | Decoración común aditiva y status conservado; códigos legacy intactos. |
| AGENT-REASON / P2 | Mismo status no distinguía saldo y cuota | `reason_code` opcional; persistencia/claim transitorios se propagan y no se confirman como FAILED. |
| DIAGNOSTIC-LEAK / P2 | Logs de fallback/integridad incluían mensajes que podían contener datos privados | Tipo de fallo y correlación, sin mensaje SQL/proveedor/prompt ni throwable crudo; sentinelas en pruebas. |

No se ha demostrado un doble cargo general ni se afirma su inexistencia por cobertura.
Se conservan las pruebas de ledger por intento, replays y ajustes; cualquier escenario
que falle debe corregirse antes de recomendar merge.

## Límites e invariantes

- ACK Kafka y commit PostgreSQL no son una transacción distribuida. En evaluación,
  resultado/outbox/estado son atómicos; el marcador de evento se confirma después.
  Caer entre ambos produce replay contra el claim/resultado durable, no otra inferencia.
- Una ejecución todavía RUNNING puede hacer que una reentrega inicial devuelva DEFERRED;
  la cola conserva la recuperación. No se roba el permiso para hacer que un test pase.
- Un lease vencido impide escribir; no puede deshacer tokens ya procesados por el proveedor.
- La retención de outbox y claves limita la ventana de replay: no se promete exactly-once eterno.
- Los errores después de una posible exposición conservan incertidumbre; no liberar claims
  o reservas solo porque un timeout o 5xx permita reintentar HTTP.
- OFF/OBSERVE/ENFORCE y la política #265 se prueban sin modificar su semántica.
- Ninguna lectura/reporting convierte un costo UNKNOWN en cero ni aplica una tarifa actual
  sobre hechos históricos. Créditos son una proyección, no otra autoridad económica.

## Validación externa bloqueada en esta rama

Gateway de borde (sanitización real), Courses real (roles/can_write), Vault real,
broker de plataforma, proveedores facturados, flags y SHA desplegados, frontends y
aceptación de contratos requieren entorno/coordinación. Testcontainers/PostgreSQL/Kafka,
HTTP local y WireMock/fakes son integración de backend, **no E2E interservicios**.
OCR/discovery reales solo se acreditan si sus pruebas no figuran omitidas.
No hay push, merge, despliegue, activación o SQL sobre bases reales en este trabajo.
