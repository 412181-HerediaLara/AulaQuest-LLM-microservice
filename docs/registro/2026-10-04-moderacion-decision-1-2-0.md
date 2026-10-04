# Moderación: decisión 1.2.0 — orden de merge, alcance y deuda declarada (EP-08) — 2026-10-04

Registro de lo que dejó la revisión del PR #53 (`POST /api/llm/moderation/v1/decisions` en contrato
1.2.0, decisiones append-only y cola de re-moderación). Resultado de la revisión: aprobado con
comentarios y sin bloqueantes. Lo que sigue deja por escrito los puntos que dependen de otras personas.

El contrato está en
[`EP-08-moderation-context-severity.md`](../contracts/adendas/EP-08-moderation-context-severity.md).

## 1. Migraciones y orden de merge

`develop` llega hasta `V59` y tiene un hueco en `V60` y `V61`. Una versión menor a la última aplicada no se
puede agregar después: Flyway no admite versiones fuera de orden y el arranque falla en toda base que ya
corrió `V59`. Por eso este PR usa **`V60` y `V61`**, las primeras libres por encima de lo que hay en `develop`.
Las versiones anteriores de este PR usaron `V44/V45`, `V51/V52` y `V54/V55`.

| Migración | Archivo | Dueño | Estado |
|---|---|---|---|
| `V60` | `V60__moderation_decision_severity_and_superseding.sql` | este PR | libre en `develop` |
| `V61` | `V61__moderation_remoderation_queue.sql` | este PR | libre en `develop` |
| `V56`–`V59` | RAG | #49, #56, #60 | ya en `develop` |

Regla para los demás PRs: **reservar `V62` en adelante** y renumerar los que ya choquen. Si algún PR abierto
todavía usa un número menor a `V59`, tiene que renumerar antes de mergear.

Texto para pegar en los PRs abiertos con migraciones:

> `develop` llega a `V59` y el PR #53 (moderación) va a entrar con `V60` y `V61`. Esta migración necesita
> un número `V62` o mayor. Flyway falla si una versión menor entra después de otra ya aplicada.

## 2. `DROP CONSTRAINT` en `V60`

`V60` borra la restricción `UNIQUE (message_id)` que `V30` creó en `llm.moderation_decisions`. Hace falta
porque las decisiones son append-only: una decisión `PENDING` y la final que la reemplaza (`supersedes_id`)
comparten `message_id`. El reemplazo es el índice único `(message_id, supersedes_id) NULLS NOT DISTINCT`,
que sigue impidiendo dos «primeras decisiones» para la misma clave.

- La restricción se busca por columna en `pg_constraint` y no por el nombre autogenerado. Si no existe,
  la migración falla; antes un `IF EXISTS` la habría ignorado en silencio.
- `V60` no está en `develop`, así que no hay bases compartidas con una versión anterior aplicada. Quien
  haya corrido la `V60` anterior en su base local debe recrearla o usar `flyway repair`.
- Aprobación: la autora la dejó por escrito. Si el equipo pide un segundo visto bueno, falta el del
  Tech Lead.

## 3. Flujo determinista anterior: sin `@Deprecated` en este PR

Con el contrato 1.2.0, el flujo determinista anterior (detectores, normalizador y motor compuesto) quedó
fuera de `POST /decisions`. Una versión previa de este PR lo marcaba con `@Deprecated(since = "EP-08")`,
pero ese código puede ser de otros equipos. Por eso **este PR no modifica esos 10 archivos**: quedan
iguales que en `develop`. El marcado como deprecated y su borrado (H03-08 y H03-09) se coordinan con
quien los mantiene.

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
