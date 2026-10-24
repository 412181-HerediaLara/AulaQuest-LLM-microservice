# G03 — Robustez de flujos del AI Gateway

## Alcance y base

- Base de implementación: `0a5f8a36249b874abbaf4549dd305f2ba4ad18ae`.
- Base integrada antes del gate: `f5c032d84` (`develop`, incluidas #301, #302, #294 y #292).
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
| Upgrade focalizado tras merge | Repetición pendiente con `clean` | El intento incremental encontró una V182 antigua en `target/classes` además de la V182 mergeada. Es un recurso compilado obsoleto tras renumerar la migración local a V184; no representa DDL aplicado ni un defecto de Flyway. |
| Gate definitivo del incremento | Pendiente | No ejecutado todavía |

## Concurrencia conocida al iniciar

- #300: Golden Set institucional de Picco; no se incorpora esa funcionalidad.
- #294: fondos aproximados por key; no equivale al saldo financiero estudiantil.
- #292: corrección de favoritos de skills; no se modifica por efecto colateral.
- #222: ONNX remoto; no se presume no facturable.
- #301: visibilidad de material del agente; no se cambia la política de secciones.
- #302: catálogo de rúbricas del corrector; no se cambia su contrato funcional.

## Taiga

No se aplican escrituras sin matriz de transiciones y aprobación según `taiga-backlog`.
El trabajo en una rama no constituye criterio para Closed/Done.
