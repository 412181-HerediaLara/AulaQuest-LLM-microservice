# EP-02 · AI Gateway, modelos y resiliencia — estado

El cierre de robustez posterior a Créditos #286 se documenta en
[recorridos F01–F29](robustez-flujos-gateway.md), con causas raíz, escenarios y lectura de
resultados reales. No confundir los gates históricos de abajo con el HEAD del incremento.

Preparación de integración Back Office sobre develop `e66a29a57` (#220 y #218 mergeadas):
[matriz de endpoints, fixtures y guía E2E](../../../contracts/equipos/tema-12-consumo-ia-pantallas.md#9-matriz-operativa-verificada--base-e66a29a57-2026-10-18).
No cambia permisos S1, DTO C1, políticas comerciales ni esquema. El E2E con Gateway/FE real
sigue pendiente de ejecución con Franco/Lucho/Infra; no se deduce de las pruebas locales.

Esta carpeta distingue el baseline del AI Gateway en `develop` del incremento económico de esta rama. El Gateway es el único
camino de ejecución de los proveedores: resuelve un deployment administrado, aplica presupuesto,
timeout, breaker y validación, y devuelve un resultado o error normalizado sin exponer detalles del
SDK. La operación TUTOR además cuenta con routing A→B→C y failover controlado.
La obligación de centralizar proveedores es arquitectónica: la matriz de consumidores del
documento de entrada declara las excepciones del baseline y la cobertura económica real.

Baseline histórico de la corrección de PR #211: develop `3ae40ec8581cdb05430bb0277a9b7df127b1e9d9`,
con #190/#205/#206 y también #210/#209/#215/#217 integradas. La ampliación usa V157.
La conexión principal de Tutor, el piso administrativo y el streaming quedaron revalidados:
clean verify con integración aprobado sobre d1b1bc407, 6.266 unitarios y 1.162 IT, cero
fallos/errores, trece omisiones documentadas e instrucciones 93,937626 %. La evidencia de
V155/ce5d77b no acredita los cambios del merge 22be770. Consultar el resultado vigente en
la matriz, separado de los gates históricos. #211 ya fue mergeada en `2d31b05e4`.
El cierre siguiente de consumos parte de develop `0dcddce82` (#219 documental incorporada).
Su evidencia se registra por separado: los números de #211 no acreditan código nuevo.
No hay políticas productivas ni activación económica. Calibración conserva la cuota y los
reintentos de #206, añadiendo solo observación física. La matriz distingue los gates previos
al rebase de la validación posterior, así como la evidencia histórica de #190.

## Entrada para lectores nuevos

Empezar por la [arquitectura del AI Gateway](../../../02-arquitectura-y-plataforma/15-ai-gateway-y-economia-durable.md).
Incluye mapas de clases, once diagramas y matriz de ownership. Esta carpeta conserva estado,
operación y evidencia; los contratos públicos siguen en contracts y no cambian en este incremento.

## Índice

| Documento | Rol | Estado frente a `develop` |
|---|---|---|
| [economia-durable](economia-durable.md) | Núcleo #190 y conexión #211 integrados; cierre de consumos | Funcional sin activar, política comercial y seguridad S1 pendientes |
| [economia-durable-pruebas](economia-durable-pruebas.md) | Matriz y ejecución del incremento económico | Evidencia local; no implica integración en develop |
| [runbook-ai-gateway](runbook-ai-gateway.md) | Arquitectura operativa, routing TUTOR, límites, normalización, breaker y auditoría | 🟢 vigente |
| [us4925-failover-smoke](us4925-failover-smoke.md) | Evidencia reproducible y smoke local del bloque de failover | 🟢 vigente |
| [model-deployments](model-deployments.md) | Catálogo de providers/deployments y su superficie administrativa | 🟢 vigente |
| [h03](h03.md) | Foto de la resiliencia base (reintentos, breaker, presupuesto y uso) | 🟡 histórica parcialmente; el routing TUTOR vigente se documenta en el runbook |
| [H10](h10.md) | Puerto de proveedor, fake y base del Gateway | 🟢 con antecedentes históricos |
| [plan-api-keys-vault-y-por-curso](plan-api-keys-vault-y-por-curso.md) | Pasos para guardar las keys en el Vault, rotarlas y configurarlas por curso (ADR-027) | Backend integrado por #182; F7/F8 y activación coordinada pendientes |
| H02 | Verificación con provider real y calibración de EVALUATOR | 🟡 pendiente: rehacer la verificación contra el SPI OpenAI-compatible; el evaluador aún puede repetir una misma ancla en las cinco dimensiones y requiere calibración con golden set |

## Estado implementado

| Bloque | Estado | Evidencia principal |
|---|---|---|
| Resolución por función y cambio administrativo sin restart | 🟢 | `ModelInvocationService`, `ModelAssignmentService` y `ModelAssignmentController` |
| Cadena TUTOR: principal y hasta dos respaldos, ordenada y persistida | 🟢 | `function_model_config` + `function_model_backups`; `GET/PUT /api/llm/model-assignments/TUTOR/candidates` |
| Failover, deadline global y recuperación natural del principal | 🟢 | `ModelInvocationService`, `TutorOperation`, `TutorGatewayExecution` y `ProviderBreakers` |
| EVALUATOR de deployment único, sin failover | 🟢 | D-88 y `ModelInvocationEvaluatorSingleDeploymentTest` |
| Auditoría durable y métricas de routing TUTOR | 🟢 con semántica fail-open | `RoutingObservability`, `JdbcRoutingAuditAdapter` y `RoutingAuditPersistenceIT` |
| Núcleo económico interno de Sprint 3 | Desactivado; baseline #182 integrado y esquema probado en PostgreSQL | `GatewayPhysicalAccounting`, V146–V148 y [matriz](economia-durable-pruebas.md) |
| Presupuesto y bitácora general de uso | 🟡 | `GatewayBudget` y `GatewayUsageLog` siguen en memoria; no confundirlos con la auditoría durable de routing |

Antecedente histórico de #190 (no acredita el cierre actual): la repetición sobre código de `041e084ea0686dde7e3b1eb896207e4273d53445` aprobó la suite
completa: 1.039 IT, 1.037 aprobados y dos omitidos por falta de modelo ONNX local, sin fallos ni errores.
Incluye 50 IT económicos PostgreSQL y 16 de compatibilidad; otros cinco tests de esquema/Flyway
pasaron en la selección unitaria. Compilación, Checkstyle/PMD y control de cobertura aprobaron:
93,48 % de instrucciones. El `verify` completo sigue **fallido** por RagAlertsPromtoolTest en
Windows. Failsafe terminó con exit 0 y un aviso de cierre forzado del fork: el dump muestra
Spring esperando detener componentes, con workers RAG esperando conexiones. Esto no acredita
un cierre limpio de la JVM ni autoriza modificar RAG. La [matriz vigente](economia-durable-pruebas.md)
conserva comandos, resultados y límites; los commits posteriores a esa cabeza técnica son documentales.

## Alcance de Sprint 2 y trazabilidad

El bloque quedó integrado en `develop` mediante los PRs/commits asociados a #4919, #4920, #4921,
#4922, #4923, #4924 y #4925. La evidencia versionada permite rastrear cada tramo sin convertir
esta carpeta en un tablero de Taiga:

| US | Aporte materializado | Referencia verificable |
|---|---|---|
| #4919 | Cadena administrativa y administración de candidatos TUTOR | `ModelAssignmentService` y `function_model_backups` |
| #4920 | Selector y failover de TUTOR | `ModelInvocationFailoverSelectorTest` |
| #4921 | Normalización de errores de provider | `GatewayFailureSignal` y pruebas de adapters |
| #4922 | Deadline y límites compartidos del recorrido | `TutorDeadlineCandidatesTest` |
| #4923 | Recuperación del principal mediante breaker | `ModelInvocationRecoverySelectorTest` |
| #4924 | Auditoría y métricas de routing | `RoutingAuditPersistenceIT`, `RoutingMetricsTest` |
| #4925 | BDD y smoke reproducible | [us4925-failover-smoke](us4925-failover-smoke.md) |

La evidencia backend de #4925 está integrada en este repositorio. No equivale al cierre integral
del bloque: los seguimientos #4955/#4956 permanecen fuera de esta evidencia documental. Para las
demás US, la tabla afirma únicamente la evidencia integrada en `develop`; su estado de gestión
externa no se infiere aquí.

## Cómo usar esta documentación

- Para entender el mecanismo y operarlo: leer el [runbook](runbook-ai-gateway.md).
- Para ejecutar o revisar la evidencia A/B/C y el smoke: usar
  [us4925-failover-smoke](us4925-failover-smoke.md).
- Para administrar catálogo, deployments y candidatos: consultar
  [model-deployments](model-deployments.md).
- Para las razones de producto que excluyen al evaluador: consultar D-88 a D-91 en
  [arquitectura](../../../02-arquitectura-y-plataforma/08-limites-seguridad-de-skills-y-evaluador.md).

La documentación de Sprint 2 refleja el baseline integrado. El núcleo económico de Sprint 3
corresponde a esta rama y conserva flags apagados. El baseline develop 84fc83682 incluye #182 y
las migraciones V141/V142/V145. Las propias V146–V148 tienen prioridad de integración por
coordinación del usuario; #205 deberá adaptar su numeración. El servidor persistente de Picco
con sus V146–V149 queda bloqueado para desplegar #190 sin un plan de compatibilidad.
El clean verify local pasó; las integraciones externas y la activación siguen pendientes.
Su diseño, estado y límites de activación se registran en los documentos económicos del índice.
