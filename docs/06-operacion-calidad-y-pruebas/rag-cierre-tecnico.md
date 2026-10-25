# G03 — cierre técnico RAG

Baseline: `76b11ab736d82f74137d92b7248aed82bee12f98`. Rama `fix/g03-cierre-tecnico-rag`.
Interfaces públicas congeladas: sin cambios de DTO, rutas, eventos, scopes, configuración externa ni política económica.

## Hallazgos y evidencia

| ID | Hallazgo | Tratamiento |
|---|---|---|
| R01 | Caché de respuesta generativa con historial compartida | Las continuaciones no leen ni escriben la caché compartida; consultas iniciales sin historial conservan caché |
| R02 | Atajos y enlaces posteriores a colisiones sin fencing | Claim comprobado bajo transacción antes de todos esos efectos |
| R03 | Retiro sin documento no deja evidencia | V190 conserva evidencia idempotente por cohorte/material/versión |
| R04 | Retiro antiguo puede afectar versiones posteriores | Limitación conservada: la versión del documento canónico no identifica la de cada enlace; sin descarte automático |
| R05 | Lectura de cuerpo bloqueada impide comprobar deadline | Cierre programado y cancelable del stream |
| R06 | Monitor de outbox no correlaciona cohorte | Predicados de resultados incorporan course_cohort_id |
| R07 | Métricas incrementadas antes de commit | Observaciones del reporter diferidas al commit |
| R08–R11 | Caché concurrente, economía, reindexación, errores seguros | R08 reforzado mediante generación e invalidación tras commit; economía/reindexación/errores conservados y contrastados con suites existentes |

## Retiro y causalidad

FILE/LINK/VIDEO mantienen versión 1. No hay garantía contractual de orden causal por timestamp.
`recorded_at` en V190 es evidencia operativa: nunca se compara para decidir cuál publicación es más nueva.
Una marca no prohíbe republicaciones. No se deduce un retiro histórico de filas anteriores a la migración.
La solución no certifica que publicaciones atrasadas de igual versión no puedan reaparecer; esta limitación
se conserva explícita sin exigir cambios a Courses para mergear las demás correcciones.

## Operación

Consultar jobs y calidad mediante los endpoints vigentes, con autorización docente. No editar filas ni borrar
claims a mano. Un fallo de proveedor utiliza los reintentos/fallback existentes. Un cuerpo de descarga que no
termina debe liberar el worker mediante el plazo interno existente. Jobs terminales y resultados del outbox
se correlacionan por cohorte/material/versión. Kafka sigue teniendo entrega repetible y deduplicación, no
exactly-once de extremo a extremo.

La primera versión puede entrar activa; los reemplazos conservan shadow indexing. Unit/topic no se convierten
en filtros nuevos. La ingesta institucional no hereda el alumno de una consulta anterior.

## Evidencia de pruebas

Primera ejecución integral: 8504 unitarias y 1689 integraciones sin fallos; el gate fue rechazado por Checkstyle y se repite tras corregir Javadoc y longitud de líneas. No declarar listo hasta
registrar HEAD final, comandos, resultados, skips y límites de cobertura. Compatibilidad externa desplegada
continúa pendiente aunque pasen los tests internos y los fixtures de contratos.

## Inventario y flujo operativo

| Flujo | Entrada | Persistencia | Resultado |
|---|---|---|---|
| Carga directa/muestra | REST docente autorizado | Documento, páginas, calidad, chunks, replay | Documento creado |
| FILE | COURSE_MATERIAL_PUBLISHED | Job, staging, documento, índices | MATERIAL_INDEXED o MATERIAL_INDEXING_FAILED |
| LINK/VIDEO | Evento vigente | Job, texto/transcripción, calidad, índices | Resultado de material |
| REPOSITORY | Evento con revisión/ruta | Job, revisión, chunks | Resultado con procedencia |
| Activación | REST docente | Enlaces, activo, auditoría | Versión activa |
| Retiro/archivo | REST o Courses | Cancelación, retiro lógico y auditoría | Material excluido |
| Chat | REST participante | Conversaciones, mensajes, replay, economía | OK, abstención o UNAVAILABLE |
| Tutor/Agente/generador/corrector | Puertos internos | Índices existentes | Evidencia autorizada |
| Reindexación | Worker | Tokens/leases de chunks | Embedding del modelo vigente |
| Benchmark/política/observación | Administración y jobs | Runs, settings, métricas y outbox | Diagnóstico vigente |

```mermaid
flowchart TD
  A[Publicación Courses] --> B[Validar y deduplicar evento]
  B --> C[Encolar job y prefetch después de commit]
  C --> D[Claim por generación]
  D --> E[Descargar y comprobar hash, firma y límites]
  E --> F[Extraer texto, OCR, visual o repositorio]
  F --> G[Chunking y embeddings por M1]
  G --> H[Persistir índices bajo claim]
  H --> I[Cerrar job y persistir resultado en outbox]
  I --> J[Publicar Kafka]
  E --> K[Clasificar fallo]
  F --> K
  G --> K
  K --> L[Backoff, FAILED, DEAD_LETTER o DEFERRED_NO_AI]
  L --> D
```

```mermaid
flowchart TD
  A[Chat] --> B[Autorización y propiedad de conversación]
  B --> C[Replay existente]
  C --> D[Filtrar fuentes activas por cohorte]
  D --> E[Caché sin historial personal y generación vigente]
  E --> F[Retrieval léxico/vectorial y compuerta de soporte]
  F --> G[Abstención sin generación]
  F --> H[Síntesis extractiva o generación M1]
  H --> I[Revisión y citas]
  I --> J[Mensajes, auditoría, replay y economía]
  H --> K[Fallback o UNAVAILABLE según configuración]
```

```mermaid
flowchart TD
  A[Retiro] --> B[Evidencia persistente sin inferir causalidad]
  B --> C[Cancelar jobs y retirar enlaces/documentos]
  C --> D[Invalidar caché]
  E[Reindexación] --> F[Claim token y lease]
  F --> G[Embeddings fuera de transacción]
  G --> H[Validar token, vigencia, modelo, contenido y actividad]
  H --> I[Guardar o descartar cierre obsoleto]
  J[Reinicio] --> K[Recuperar jobs/claims vencidos]
  K --> L[Retry o terminal con outbox]
```

## Estados, errores y consumidores

Los jobs conservan QUEUED, RUNNING, SUCCEEDED, FAILED, DEAD_LETTER y DEFERRED_NO_AI.
Los errores públicos conservan ProblemDetail y sus códigos vigentes. MATERIAL_INDEXING_FAILED mantiene
OBJECT_NOT_FOUND, OBJECT_ACCESS_DENIED, HASH_MISMATCH, SIZE_LIMIT_EXCEEDED, UNSUPPORTED_MEDIA_TYPE,
INVALID_FILE, EMBEDDING_UNAVAILABLE y QUALITY_CHECK_FAILED. Un error técnico no se presenta como una
abstención sin evidencia; los fallbacks explícitos y UNAVAILABLE son comportamientos válidos existentes.

No se cambia el modelo, sus dimensiones, prompts, rankings, chunking ni políticas comerciales. Los tests de
software no certifican calidad académica. Los cambios concurrentes #324 (HTML), #317 (auditoría) y #321
(parámetros) quedan fuera de la rama; no se copian implementaciones.

## Matriz de regresiones

| Escenario | Prueba | Estado antes del gate |
|---|---|---|
| Historial privado no entra a caché compartida | RagChatServiceBranchesTest | Focalizada aprobada |
| Caché de consulta inicial y conversación propia | RagChatServiceBranchesTest | Focalizada aprobada |
| Claim obsoleto no reutiliza versión activa | RagMaterialIndexerTest | Focalizada aprobada |
| Cuerpo de descarga no termina | PresignedObjectDownloadAdapterTest | Focalizada aprobada |
| Observaciones tras commit y rollback | RagCommittedObservationTest | Probado en la primera suite integral; cierre final en reporte de verificación |
| Invalidación separa escrituras tardías | RagQueryGuardrailTest | Focalizada e integral aprobadas |
| Retiro sin material, duplicado y republicación | RagIngestionJobRepositoryIT | Integración focalizada e integral aprobadas |
| Upgrade desde esquemas históricos | GatewayEconomicUpgradeIT | Integración focalizada e integral aprobadas |
| Fencing, retiros y eventos terminales | RagReindexFencingIT, RagRetirementCacheIT, RagMaterialResultEventsIT | Integración focalizada e integral aprobadas |
| Orden causal de versiones ambiguas | Contrato insuficiente | BLOQUEADO, no se descartan publicaciones |
| Consumidores desplegados | Checklist del handoff | E2E externa pendiente |

## Taiga

Épica #339: 19 US y 226 tareas leídas en planificación; sin escrituras. Las US #3964, #3978, #3999,
#7443 y #8350 tienen diferencias entre estado de US y tareas, pero no se cierran sin contrastar CA y
PR mergeadas. #7086 corresponde a interfaz; #7912 es una propuesta económica, no una autorización de
política nueva; #10918 mantiene la decisión de despliegue remoto externa. #222 está cerrada sin merge.
Antes de merge, cualquier propuesta de estado es como máximo Ready for test, sujeta a aprobación de filas.
