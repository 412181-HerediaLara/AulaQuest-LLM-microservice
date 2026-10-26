# G03 — Robustez de flujos del AI Gateway

## Alcance y base

- Base de implementación: `0a5f8a36249b874abbaf4549dd305f2ba4ad18ae`.
- Base integrada antes del gate final: `67d23ebf1` (`develop`, incluidas #301,
  #302, #294, #292, #305, #303, #306, #300, #304 y #307).
- Rama: `feature/s03/llm-s03-h7903-robustez-flujos-gateway`.
- Worktree independiente; no se reutiliza el de Créditos (#286).
- Plan aprobado: fronteras transaccionales, claims/fencing, outbox, selección por cohorte,
  errores públicos, `reason_code` aditivo y regresiones de los recorridos F01–F29.
- Autorizada una migración mínima nueva para el claim de reindexado RAG.
- No se autoriza push, merge, despliegue, modificación de secretos ni operación sobre bases reales.

## Registro de validación

Esta sección se completa con resultados observados. La existencia de una prueba no acredita
su ejecución; una integración local con proveedor simulado no es una E2E interservicios.

| Escenario | Estado | Evidencia |
|---|---|---|
| Transacción exterior del listener del agente | Reproducido antes de la corrección | `AgentMentionTransactionIT`: 1 fallo, esperaba false y recibió true; compilación previa de la base; log temporal `g03-agent-boundary-before.log` |
| Regresiones focalizadas tras corrección | Aprobadas en PostgreSQL local | 368 unitarias y 68 IT, sin fallos, errores ni omisiones. Incluyen claim/fencing de evaluación, reindexado, material, subida, agente y benchmark. |
| Calidad sobre código corregido | Aprobada antes de integrar develop | Checkstyle 0 violaciones; PMD 0 violaciones. Se repetirá en el gate definitivo. |
| Upgrade focalizado tras merge | Corregido con compilación limpia | El intento incremental encontró una V182 antigua en `target/classes` además de la V182 mergeada. `clean compile` retiró ese recurso obsoleto; Testcontainers aplicó la migración de claims RAG (hoy V185) después de V183. No representa DDL aplicado ni un defecto de Flyway. |
| Primer gate integral | Falló en una expectativa de mensaje obsoleta | `ProviderErrorRedactionTest` esperaba el detalle genérico, mientras el handler preserva el rechazo seguro y específico; se actualizó el test y se eliminó un `code` duplicado del OpenAPI. |
| Segundo gate integral | Falló en un fixture de atribución | `AiCallAttributionPropagationTest` configuraba el generador global, pero la invocación con cohorte resuelve su asignación por curso; se completó el fixture y pasó focalmente. |
| Tercer gate integral | Detectó dos regresiones de compatibilidad | `RequestIdAsyncApiContractTest` fijaba la versión anterior al `reason_code` aditivo (9.12.0). `EvaluatorOutputGuardTest` exigía dimensión y largo del solapamiento en el log; se conservaron como metadatos sanitizados, sin registrar contenido. Ambas pruebas pasaron focalmente. |
| Gate integral tras integrar `fd0b8a518` | Aprobado sobre el código corregido | `clean compile` y `clean verify -Dintegration=true`: 8.117 unitarias (11 omitidas), 1.680 IT (2 omitidas), sin fallos ni errores; PostgreSQL y Kafka Testcontainers ejecutados. Checkstyle y PMD: 0 violaciones. JaCoCo app: 96,13 % instrucciones, 95,90 % líneas, 85,73 % ramas; `jacoco:check@check` aprobado. |
| Matriz ejecutada F01–F29 | 29 recorridos con escenarios seleccionados aprobados | `gateway-flow-evidence.ps1` leyó 1.233 XML de la tanda limpia; no equipara esas selecciones a cobertura exhaustiva ni a E2E interservicios. Las 13 omisiones se informan por separado. |
| Integración de #307 | Compilación y 17 tests focalizados aprobados | Se preservaron OpenAPI 4.21.1, el asistente de rúbricas y las respuestas seguras del Gateway; `clean compile` pasó. |
| Gate sobre el HEAD de entrega | No acreditado | La ejecución integral posterior a #307 se interrumpió por instrucción del usuario. El gate verde previo corresponde al HEAD `74ee6b907`, no al merge final; la rama requiere otra ronda completa antes de afirmar que está lista para mergear. |

## Concurrencia conocida al iniciar

- #300: Golden Set institucional de Picco; no se incorpora esa funcionalidad.
- #294: fondos aproximados por key; no equivale al saldo financiero estudiantil.
- #292: corrección de favoritos de skills; no se modifica por efecto colateral.
- #222: ONNX remoto; no se presume no facturable.
- #301: visibilidad de material del agente; no se cambia la política de secciones.
- #302: catálogo de rúbricas del corrector; no se cambia su contrato funcional.
- #303: entorno y E2E del servidor; se integran sus cambios sin ejecutar su suite
  contra el entorno compartido.
- #305: reversión de favoritos de skills; se conserva íntegra, sin modificarla.
- #306: reaplicación de favoritos de skills y sus IT; se integra sin alterar el
  código de esa funcionalidad.

## Taiga

No se aplican escrituras sin matriz de transiciones y aprobación según `taiga-backlog`.
El trabajo en una rama no constituye criterio para Closed/Done.
