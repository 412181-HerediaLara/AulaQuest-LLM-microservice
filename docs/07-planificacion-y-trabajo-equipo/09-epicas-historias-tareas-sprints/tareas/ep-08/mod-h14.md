# Tareas — MOD-H14 · Bloquear lo claro cuando no hay IA que modere

> **Historia:** [`../../historias/ep-08/mod-h14.md`](../../historias/ep-08/mod-h14.md) · Disca 15 h.
> Fuente: plan [`20-moderacion-respaldo-sin-ia-plan.md`](../../../../02-arquitectura-y-plataforma/20-moderacion-respaldo-sin-ia-plan.md), tareas 1 a 4.

| ✔ | ID | Tarea | h | Responsable | Depende de | Terminada cuando |
|:-:|---|---|--:|---|---|---|
| 🟡 | `H14-01` | Motor de reglas sin IA (`FallbackRuleEngine` detrás de `FallbackModerationPort`), las seis listas y los interruptores en `application.yml` | 5 | Disca | — | `FallbackRuleEngineTest` en verde: amenaza, insulto dirigido, autolesión, `!` pegado, `@mención`, discurso referido y lista faltante (CA1, CA2, CA6) |
| 🟡 | `H14-02` | Medición en CI contra el corpus y casos propios de autolesión | 3 | Disca | H14-01 | `FallbackRuleEngineCorpusTest` en verde: 0 inocentes bloqueados, 0 `ALTA` como `MEDIUM`, toda autolesión detectada (CA5) |
| 🟡 | `H14-03` | Prioridad en la cola de re-moderación: migración `priority` y `ORDER BY priority DESC, enqueued_at` | 3 | Disca | — | `ModerationRemoderationQueueJdbcRepositoryTest`: la prioridad alta sale primera y, a igual prioridad, el orden de llegada se mantiene (CA3). Necesita el OK de la migración (`AGENTS.md` §3) |
| 🟡 | `H14-04` | Enganchar el respaldo en `ModerationCandidateDecisionService` (sin proveedor, timeout o falla) + gate de calidad | 4 | Disca | H14-01, H14-03 | `ModerationCandidateDecisionServiceTest` en verde (CA1–CA4, CA7) y `./mvnw verify` con cobertura ≥ 90 % |

> 🟡 = hecha en local en `feature/moderacion-respaldo-sin-ia`, sin commit (2026-10-17). Hoy bloquea 12 de los 64
> dañinos del corpus (9 insultos, 3 amenazas); los otros 52 quedan `PENDING`, como sin respaldo.
