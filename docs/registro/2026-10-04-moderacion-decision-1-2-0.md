# Moderación: decisión 1.2.0 — orden de merge, alcance y deuda declarada (EP-08) — 2026-10-04

Registro de lo que dejó la revisión del PR #53 (`POST /api/llm/moderation/v1/decisions` en contrato
1.2.0, decisiones append-only y cola de re-moderación). Resultado de la revisión: aprobado con
comentarios y sin bloqueantes. Lo que sigue deja por escrito los puntos que dependen de otras personas.

El contrato está en
[`EP-08-moderation-context-severity.md`](../contracts/adendas/EP-08-moderation-context-severity.md).

## 1. Migraciones y orden de merge

`develop` llega hasta `V53`. Este PR agrega `V54` y `V55`, que no pisan a ninguna migración de `develop`.
Flyway no admite versiones fuera de orden: si una rama entra después con un número menor a un `V55` ya
aplicado, el arranque falla. Por eso **este PR debe mergearse antes** que los que siguen.

| Migración | Archivo | Dueño | Estado |
|---|---|---|---|
| `V54` | `V54__moderation_decision_severity_and_superseding.sql` | este PR | libre en `develop` |
| `V55` | `V55__moderation_remoderation_queue.sql` | este PR | libre en `develop` |
| `V53` | usada por #49 | #49 | ya tomada por `develop`: renumerar |
| `V51` | usada por #59 | #59 | ya tomada por `develop`: renumerar |
| `V56`, `V57` | usadas por #56 y #60 | #56 / #60 | chocan entre sí: coordinar |

Regla para los demás PRs: **reservar `V56` en adelante** y renumerar los que ya chocan.

Texto para pegar en #49, #59, #56 y #60:

> `develop` llega a `V53` y el PR #53 (moderación) va a entrar con `V54` y `V55`. Esta migración
> necesita un número `V56` o mayor y distinto al de los otros PRs abiertos. Flyway falla si una versión
> menor entra después de otra ya aplicada.

## 2. `DROP CONSTRAINT` en `V54`

`V54` borra la restricción `UNIQUE (message_id)` que `V30` creó en `llm.moderation_decisions`. Hace falta
porque las decisiones son append-only: una decisión `PENDING` y la final que la reemplaza (`supersedes_id`)
comparten `message_id`. El reemplazo es el índice único `(message_id, supersedes_id) NULLS NOT DISTINCT`,
que sigue impidiendo dos «primeras decisiones» para la misma clave.

- La restricción se busca por columna en `pg_constraint` y no por el nombre autogenerado. Si no existe,
  la migración falla; antes un `IF EXISTS` la habría ignorado en silencio.
- `V54` no está en `develop`, así que no hay bases compartidas con una versión anterior aplicada. Quien
  haya corrido la `V54` anterior en su base local debe recrearla o usar `flyway repair`.
- Aprobación: la autora la dejó por escrito. Si el equipo pide un segundo visto bueno, falta el del
  Tech Lead.

## 3. `@Deprecated` en código fuera de `POST /decisions`

Con el contrato 1.2.0, el flujo determinista anterior quedó fuera de `POST /decisions`. Se marcó con
`@Deprecated(since = "EP-08")` y el comentario «se borra en H03-09». Las anotaciones no cambian el
comportamiento. Archivos alcanzados:

- Puertos: `DeterministicModerationPort`, `ModerationDetectorPort`, `TextNormalizerPort`.
- Detectores y motores: `CodeObfuscationDetector`, `CompositeModerationDetector`,
  `DeterministicModerationEngine`, `ProfanityDetector`, `SpamDetector`, `TextNormalizationPipeline`.
- Servicio: `ModerationDegradationService`.

**Pendiente:** el visto bueno de quien mantiene esos archivos.

## 4. Deuda declarada fuera del PR

Conviene abrir una issue enlazada por cada punto:

- `INT-01`: `course_id` y `sender_id` quedan `NULL` en la cola y en las decisiones hasta cerrar el
  contrato con G02.
- `MOD-H08`: los clasificadores llaman directo a OpenAI y Groq, sin AI Gateway M1.
- `INT-06`: el `BLOCK` 1.2.0 no abre incidente (decisión D-3). Si se reactiva el plan B, hay que revisar
  apelaciones, resolución, métricas y la purga por `incident_id`.
- Contrato 1.2.0: es incompatible con 1.1 y no tiene la firma de G02. Es aceptable como borrador sin
  consumidores (E-2). Lo que salga de `INT-01` debe entrar como versión nueva.

## 5. Riesgo de conflicto con otros PRs

`COBERTURA-DE-CONTRATOS.md` puede chocar con #56 y #60. Las migraciones, ver el punto 1.
