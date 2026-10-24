# G03 — Moderación: robustez y evidencia

Fecha: 2026-10-24. Base: origin/develop 6f68872713265490d1e3453b1e082be8153b0a94 (incluye PR #314). PR #316 consultada abierta: reserva V187/V188; este incremento utiliza V189. No se modifican migraciones históricas, repositorios consumidores ni servidores.

## Alcance y decisiones

Se audita el código vigente, no se agregan políticas ni funcionalidades. ALLOW/BLOCK/PENDING, severidades y categorías existentes se conservan. NO_AI y cuota interna agotada mantienen el determinista explícito; UNKNOWN y fallos técnicos sin evidencia no producen ALLOW. Un agotamiento técnico comunica EXPIRED por el evento existente. La nueva información diagnostic_code es opcional.

## Inventario

| Funcionalidad | Entrada / actor | Consumidor | Componentes | Resultado / persistencia | Estado |
|---|---|---|---|---|---|
| Candidato social y replay | REST / servicio autorizado | Chat/Notificaciones | CandidateDecisionService, router, M1 | ALLOW/BLOCK/PENDING; decisiones append-only | Implementado |
| Re-moderación | Cola PostgreSQL / worker | Chat por llm.events | RemoderationWorker | decisión sucesora + outbox + DONE atómicos | Implementado |
| Expiración | scheduler / TTL o intentos | Chat | ExpiryWorker, ExpiredDecisionNotifier | FAILED + EXPIRED; texto borrado | Implementado |
| Reversión | chat.events / Chat | métricas internas | ReversalListener, ReversalService | deduplicación y falso positivo | Implementado |
| Moderación de respuesta del agente | llamada interna / AgentMentionService | Agente y comunidad indirectamente | DecisionService, DegradationService, ContextualAdapter, M1 | ALLOW o respuesta retenida | Existente, parser/contexto reforzados |
| Políticas y calibración | REST administrativo / ADMIN | Back Office | PolicyService, PreviewService, ActivationRule | versiones, exámenes, auditoría | Existente, fingerprint reforzado |
| Corpus, golden y caché | REST administrativo / ADMIN | Back Office | Corpus/Golden/Completion | respuestas por configuración, examen pareado | Existente, locks reforzados |
| Métricas y disponibilidad | lecturas internas/administrativas | Operación | MetricsService, Gateway | contadores, estado, ledger físico | Existente, cardinalidad acotada |

No se encontró entrada específica de publicaciones o foros de Comunidad al candidato social: Comunidad consume la respuesta del agente; su moderación humana no se traslada a llm-service. No se añade procesamiento masivo de contenido libre: batch corresponde al corpus existente.

## Flujos

```mermaid
flowchart TD
 A[POST decisions autorizado] --> B[Validación y replay]
 B -->|existente| R[Decisión persistida]
 B -->|nuevo| C[Modo del curso]
 C -->|UNKNOWN| P[PENDING + cola en transacción]
 C -->|NO_AI| D[Determinista existente]
 C -->|AI_ENABLED| G[M1: cuota, breaker, timeout y registro físico]
 G -->|válida| V[Severidad y categoría vigentes]
 G -->|cuota interna explícita| D
 G -->|respuesta inválida / fallo / timeout| P
 D -->|sin evidencia permitida por política| L[ALLOW]
 D -->|insulto / amenaza| K[BLOCK]
 D -->|autolesión / respaldo apagado| P
 V --> S[Persistir vencedor de idempotencia]
 L --> S
 K --> S
 P --> R
 S --> R
```

```mermaid
flowchart TD
 A[Claim SKIP LOCKED] --> B[token + generación + lease + intento]
 B --> C[Comprobar ownership en transacción corta]
 C -->|perdido| Z[Descartar resultado tardío]
 C -->|vigente| D[Clasificar fuera de transacción]
 D --> E[Transacción: revalidar claim y bloquear fila]
 E -->|perdido / expirado| Z
 E -->|válido| F[Decisión sucesora + outbox + DONE]
 E -->|fallo recuperable| G[Backoff y liberar lease]
 G --> A
 E -->|agotado sin evidencia / TTL| H[FAILED + EXPIRED]
 F --> I[Publicador outbox: reintentos y Kafka]
 H --> I
```

La entrega es al menos una vez. No se promete exactly-once externo: el consumidor conserva su deduplicación por event_id. El fencing impide que un dueño anterior publique una decisión tras perder ownership. Una caída después del proveedor puede repetir la inferencia; los intentos físicos tienen identidad propia, no se borra su costo.

## Estados y errores

| Condición | Resultado | Diagnóstico opcional | Recuperación / persistencia |
|---|---|---|---|
| Clasificación válida baja | ALLOW / LOW | ausente | decisión append-only |
| Clasificación válida media/alta | BLOCK / MEDIUM o HIGH | ausente | categoría pública existente |
| NO_AI explícito, NONE | ALLOW / LOW determinista | NO_AI | sin invocación paga |
| Cuota interna, NONE | ALLOW / LOW determinista | QUOTA_EXHAUSTED | política explícita conservada |
| Curso desconocido | PENDING | COURSE_AI_MODE_UNKNOWN | cola, reintento, nunca ALLOW implícito |
| Timeout | PENDING | TIMEOUT | cola y backoff |
| Proveedor caído / sin respuesta | PENDING | PROVIDER_UNAVAILABLE o TECHNICAL_FAILURE | cola y backoff |
| 429 externo | PENDING | PROVIDER_RATE_LIMITED | no confundir cuota interna |
| Breaker abierto | PENDING | CIRCUIT_OPEN | esperar recuperación |
| Credencial/Vault | PENDING | CREDENTIAL_UNAVAILABLE | revisar configuración y secretos |
| Flag ausente, scores inválidos, salida contradictoria | PENDING | INVALID_MODEL_RESPONSE | sin aprobación por defecto |
| Agotamiento técnico sin evidencia | PENDING + EXPIRED | RETRIES_EXHAUSTED | FAILED, revisión ya existente del consumidor |
| TTL | PENDING + EXPIRED | TTL_EXPIRED | FAILED y borrado de texto |
| Request inválido | 400 ProblemDetail existente | no requerido | corregir request |
| Principal ausente / scope insuficiente | 401 / 403 existentes | no requerido | seguridad vigente, sin permisos nuevos |
| PostgreSQL falla | error existente / rollback | no requerido | no confirmar decisión parcial |
| Kafka falla | outbox pendiente | no requerido | reintento del publicador existente |
| Reversión con message_id incorrecto | dead-letter existente | interno | no sumar falso positivo ajeno |
| Resultado tardío de claim vencido | sin nueva decisión/evento | interno | dueño nuevo o TTL conserva control |

No se exponen mensajes crudos de proveedores, secretos, prompts ni stack traces en diagnósticos públicos. Los códigos no sustituyen la decisión ni deben usarse como nueva máquina de estados.

## Persistencia, economía y seguridad

V189 añade token/generación/lease, correlación y diagnóstico a la cola, sender_id nullable a decisiones y fingerprint nullable a exámenes; los datos anteriores reciben generación cero y campos opcionales nulos. La toma de trabajo contabiliza intentos incluso ante reinicio; el lease es de 60 segundos. Las llamadas externas no mantienen bloqueos de resolución abiertos. La resolución y el vencimiento se excluyen mediante el lock de la misma fila.

La credencial y deployment asignados se propagan al registro físico. AiCallDomain es MODERATION, aunque exista identidad del alumno. Se limpia ProviderCostScope al cruzar los hilos para no heredar pagador estudiantil. Precios o tokens desconocidos mantienen las capacidades de representación del ledger compartido; no se inventan ceros. No se invocan proveedores pagos en las pruebas.

El examen administrativo guarda fingerprint de proveedor/modelo/configuración. Un examen histórico sin fingerprint continúa legible, pero no acredita una configuración actual: corresponde ejecutar el preview existente antes de activar. El lock de completar corpus se libera si falla la adquisición, se rechaza el job o se cierra el executor; ante fallo de unlock se descarta la sesión física.

## Evidencia y límites

La matriz de compatibilidad está en el handoff. Las pruebas focalizadas iniciales ejecutaron 617 casos, sin fallos (8 omitidos). El resultado final y los comandos exactos se entregan con el gate; esta cifra no representa la suite integral ni demuestra E2E externo.

Las regresiones incluyen ModerationConsumerCompatibilityTest (DTO anterior real), OpenAiModerationAdapterTest (evidencia malformada), RoundRobinModerationRouterTest (cuota frente a breaker), ModerationNoAiDecisionTest (UNKNOWN), ModerationRemoderationWorkerTest y ModerationRemoderationNoAiTest (agotamiento), ModerationFencingIT (reclaim, TTL, correlación), GatewayEconomicUpgradeIT (upgrade de esquemas).

Pendientes E2E externos: despliegue conjunto con API Gateway y consumidores, credenciales/Vault reales, disponibilidad real del broker y experiencia visual del frontend. No se declaran probados por deserializar DTOs ni por Testcontainers.

## Taiga

Consulta de planificación: épica 340, 23 US y 129 tareas; búsqueda de moderación reconciliada en 216 resultados, incluyendo H13b #8309 sin épica y nueve tareas cerradas. La relación de Gateway 170 estaba truncada a 30: se recuperaron las 38 US usando estados. No se cambió Taiga.

| Conjunto | Evidencia | Actualización propuesta | Condición |
|---|---|---|---|
| Moderación ya mergeada | código, PR y tests existentes | conciliar estados históricos New | revisión de cada relación y evidencia |
| Robustez de esta rama | commits y regresiones | Ready for test como máximo | antes de merge, aprobación de filas |
| Cierre de robustez | merge y gate final | Closed/Done | después de merge comprobado |
| Chat/Comunidad/UI | inspección de repositorios | registrar E2E pendiente | no asignarles adaptación obligatoria |
| Dependencias Gateway #316 | PR abierta | seguimiento separado | no copiar su implementación |

No se atribuye cierre de una historia completa únicamente a este incremento ni se modifican relaciones o estados sin la aprobación requerida por la skill.


## Hallazgos M01–M20 y evidencia de cierre

El estado de implementación no sustituye el resultado del gate final. P1 corresponde a seguridad/persistencia/contrato; P2 a trazabilidad y operación; P3 a documentación de métricas.

| ID | Prioridad | Corrección / decisión | Regresión / evidencia | Estado |
|---|---|---|---|---|
| M01 | P1 | Omni exige flagged y evidencia válida | OpenAiModerationAdapterTest | Corregido, validación focalizada |
| M02 | P1 | Contextual vacío/incompleto lanza fallo seguro | ContextualModerationClientAdapterTest | Corregido |
| M03 | P1 | Scores finitos y en rango; marcado sin scores rechazado | ModerationClassifierPortTest, adapter tests | Corregido |
| M04 | P1 | UNKNOWN pendiente; agotamiento técnico NONE expira | NoAiDecisionTest, RemoderationWorkerTest | Corregido |
| M05 | P1 | Breaker cuenta como fallo; cuota exclusiva separada | RoundRobinModerationRouterTest | Corregido |
| M06 | P1 | Claim al comenzar cada trabajo, token/generación/lease; intentos al reclamar | ModerationFencingIT, QueueRecoveryIT | Corregido |
| M07 | P1 | Revalidación ownership/TTL y serialización con expiración | ModerationFencingIT | Corregido; E2E reinicio de proceso externo pendiente |
| M08 | P1 | Contextual productivo atraviesa M1, parser defensivo | client tests, wiring existente | Corregido; proveedor/Vault reales no probados |
| M09 | P1 | Destino asignado conserva deployment/credencial, alias funcional separado | GatewayModerationClassifier y ClassifierHttp; tests Gateway | Corregido; atribución física desplegada pendiente |
| M10 | P1 | Replay valida hash y origen conocido; nuevas decisiones guardan sender_id | FencingIT/origin, CandidateDecisionServiceTest | Corregido; histórico sin emisor no inventa datos |
| M11 | P2 | Contexto capturado antes de enviar a hilo; metadata de cola durable | ExecutionContextTest, FencingIT | Corregido |
| M12 | P2 | Logs de fallos usan tipos seguros; IDs saneados | pruebas existentes de escenarios y lectura del diff | Corregido; QA de logs desplegados pendiente |
| M13 | P2 | Tags acotados y contador tras confirmación | NoAiDecisionTest, transacciones y métricas | Corregido |
| M14 | P2 | Cierre de conexión/lock ante adquisición, unlock, rechazo y shutdown | ModerationCompletionJdbcLockTest, Completion IT (rechazo) | Corregido; JDBC probado focalmente, rechazo incluido en gate |
| M15 | P2 | Reversión vincula mensaje-decisión; null JSON rechazado | ReversalListenerTest, ReversalService | Corregido |
| M16 | P2 | Diagnóstico opcional REST/Kafka y replay | ConsumerCompatibilityTest, contratos/hash | Corregido; utilización visual opcional |
| M17 | P2 | Alerta H15 continúa apagada; no se agrega capacidad nueva | mapper y configuración existentes | Limitación documentada, fuera de producto autorizado |
| M18 | P2 | Arquitectura, contrato, matriz, runbook y handoff actuales | documentación de este incremento | Actualizado |
| M19 | P2 | Examen ligado a proveedor/modelo/fingerprint actuales | PolicyExams, PolicyService/Preview IT | Corregido; históricos legibles requieren preview vigente |
| M20 | P3 | Estadísticas de incidentes se identifican como legado | runbook y vista general | Documentado, sin nuevo producto de reportes |

## Matriz de escenarios

| Recorrido | Éxito / rechazo | Error / recuperación | Evidencia local | Estado antes del gate final |
|---|---|---|---|---|
| REST social | ALLOW/BLOCK/PENDING y replay | validación, autorización, timeout y fallo proveedor | CandidateScenariosTest, DecisionControllerTest | PROBADO focal; resto sujeto al gate |
| Clasificadores | respuestas válidas y severidad | vacíos, null, rango, contradicción | Omni/Groq/Contextual adapter tests | PROBADO focal |
| Modos/cuota | NO_AI y cuota explícita | UNKNOWN, breaker + cuota | NoAiDecisionTest, RouterTest | PROBADO focal |
| Cola | decisión sucesora y outbox | reinicio de repositorio, concurrencia, rollback | QueueRecoveryIT | PROBADO focal (12 casos) |
| Fencing/TTL | dueño vigente | vencido/reclaim/expiración | ModerationFencingIT | PROBADO focal (4 casos, incluido origen y TTL) |
| Política/admin | activar, rollback, idempotencia | examen faltante/configuración distinta | PolicyService/Admin/Refresh IT | PROBADO focal tras actualizar fixtures |
| Upgrade | esquemas históricos, checksums, filas | versión aditiva y metadata nullable | GatewayEconomicUpgradeIT | PROBADO focal |
| Kafka | outbox y deserialización anterior | duplicados, publicación y recuperación | EventOutboxKafkaFlowIT, publisher/listener tests | PARCIAL hasta gate integral |
| Economía | dominio MODERATION y destino | timeout, uso parcial/desconocido, sin pagador alumno | Gateway tests, ExecutionContextTest | PARCIAL hasta gate |
| Completion | corpus y respuestas por config | shutdown, rechazo, error JDBC | CompletionJdbcLockTest y Completion IT | PARCIAL hasta gate |
| Calidad con modelos pagos/tráfico representativo | clasificación semántica | evasión multilingüe real | grabaciones existentes, sin proveedor pago | BLOQUEADO donde falten grabaciones |
| Integración desplegada/UI | consumidores reales | broker/Vault/Gateway reales | checklist del handoff | BLOQUEADO externo |
| Multimedia/nuevos foros | no existe entrada identificada | no aplica | inventario | NO APLICA |


La conciliación detallada por US y versión está en [moderacion-taiga.md](moderacion-taiga.md). Última ronda focalizada: 650 tests unitarios (8 omitidos), y 16 IT de fencing/recuperación sin fallos. Los demás 59 IT de política/upgrade pasaron en la ronda precedente. El gate final debe revalidar todos los cambios posteriores.

Coordinación Flyway: V189 evita colisionar con V187/V188 de #316, pero no autoriza desplegar fuera de orden. Antes de publicar una versión que aplique V189, incluir las migraciones inferiores que finalmente se aprueben o acordar la numeración de las migraciones aún no publicadas. No se editarán migraciones ya aplicadas ni se habilitará outOfOrder para eludir esta coordinación.

Regresión final de dominio: 873 casos unitarios sin fallos (8 omitidos) y 204 casos de integración sin fallos. Incluye NaN/infinito, prioridad de autolesión aun con UNKNOWN, conteo al reclamar sin duplicarlo al reprogramar, replay con cohorte confirmada y el recorrido HTTP → cola → outbox → Kafka que expira un fallo técnico sin aprobar. Los fixtures de demo/replay confirman explícitamente el modo de la cohorte; no habilitan una excepción productiva para UNKNOWN.
