# Propuesta de evolución de `ATTEMPT_CLOSED` (Tema 05 → Tema 07)

- **Estado:** propuesta funcional acordada por escrito entre Tema 05 y Tema 07 el 2026-10-09 y 2026-10-10.
  `llm-service` ya lee `outcome` y publica `SCORE_NOT_EVALUATED` en la rama
  `feature/evaluador-resultado-sin-nota` (AsyncAPI 8.3.0), **pendiente de merge a `develop`**. Los campos
  `interaction_id`, `position`, `at`, `conversation_id` y `close_reason` se aceptan y se ignoran.
- **Referencia:** `develop` en `0382908d` más esa rama; AsyncAPI 8.3.0, OpenAPI 3.2.0.
- **US:** #4463, tarea #5041. Origen: cartas de Tema 05 y Tema 07 del 2026-10-09 y la confirmación de Tema 05
  del 2026-10-10 (ver [registro](../../registro/2026-10-09-g03-evaluador-us-4463.md)).
- **Lectura:** «acordado» = ambos equipos lo dijeron por escrito; «propuesto» = una parte lo propuso y la otra
  lo aceptó como propuesta; «implementado» = existe en el código mergeado de ese equipo.

## 1. Alcance y compatibilidad con v1

- El cambio es **aditivo**: `event_version` sigue en `1`. Un evento v1 histórico (sin los campos nuevos) se
  procesa igual que hoy.
- Los campos nuevos son **opcionales** para consumir eventos históricos. Tema 05 los envía en los eventos nuevos.
- No cambia el contrato HTTP del tutor.
- Lo que hoy consume `llm-service` está en [estado de la integración](../../06-operacion-calidad-y-pruebas/04-estado-de-implementacion/ep-05/estado-integracion-attempt-closed.md).

## 2. Envelope y headers

Sin cambios: `event_id`, `event_type`, `event_version`, `timestamp`, `producer`, `payload`. Productor
`tema-05-practice-service`. Key Kafka: `attempt_id` (UUID textual). Headers del mensaje: `eventId`, `eventType`,
`traceparent`, `X-Request-Id`.

## 3. Payload

```json
{
  "event_id": "uuid",
  "event_type": "ATTEMPT_CLOSED",
  "event_version": 1,
  "timestamp": "2026-10-09T15:10:00Z",
  "producer": "tema-05-practice-service",
  "payload": {
    "attempt_id": "uuid",
    "course_cohort_id": "uuid",
    "learner_id": "uuid",
    "challenge_id": "uuid",
    "conversation_id": "uuid | null",
    "close_reason": "SUBMITTED",
    "transcript": [
      { "interaction_id": "uuid", "position": 0, "role": "student", "content": "texto", "at": "2026-10-09T15:01:00Z", "outcome": "completed" },
      { "interaction_id": "uuid", "position": 1, "role": "tutor", "content": "texto", "at": "2026-10-09T15:01:03Z", "outcome": "completed" }
    ]
  }
}
```

| Campo | Regla | Estado |
|---|---|---|
| `attempt_id`, `course_cohort_id`, `learner_id` | UUID no nulos (ya vigentes) | Implementado (listener) |
| `challenge_id` | UUID, obligatorio para Tema 05 | **Acordado.** Hoy `llm-service` lo lee como opcional; sin él no puede aplicar la compuerta de calibración. |
| `conversation_id` | UUID o `null`. Informativo: `llm-service` no lo usa para evaluar. Tema 05 manda `null` si consolida varias conversaciones | **Acordado**; no implementado en T07 (no se lee) |
| `close_reason` | `SUBMITTED`, opcional. `EXPIRED` queda para cuando Tema 05 tenga una transición autoritativa | **Acordado** como alcance inicial; no implementado en T07 (no se lee) |
| `transcript` | Array siempre presente, puede ser `[]` | Implementado (se valida que sea array) |

## 4. Turnos

| Campo | Regla | Estado |
|---|---|---|
| `interaction_id` | UUID estable de la interacción; igual para pregunta y respuesta | Propuesto por T05, aceptado por T07; **T07 no lo lee** |
| `position` | Entero desde `0`, consecutivo, igual al índice. Lo garantiza Tema 05; **`llm-service` no lo valida** | idem |
| `role` | `student` o `tutor` | **Acordado**; implementado (el evaluador lee `student`) |
| `content` | Texto no vacío, idioma original | Implementado (se lee) |
| `at` | ISO-8601 UTC con `Z`: registro de la pregunta o recepción de la respuesta en Tema 05 | Propuesto; **T07 no lo lee** |
| `outcome` | `completed`, `blocked` o `unavailable`. Una pregunta `unavailable` no lleva turno del tutor | Acordado; **implementado en T07** (rama sin mergear): un turno `unavailable` no va al modelo ni se penaliza |

Compromiso de T07, cumplido en la rama `feature/evaluador-resultado-sin-nota`: leer `outcome` y no penalizar
fallas del servicio. Se avisa a Tema 05 cuando entre a `develop`.

## 5. Casos

| Caso | Regla acordada | Comportamiento hoy en `llm-service` |
|---|---|---|
| Chat con respuestas `completed` | Evaluar | Evalúa |
| `transcript: []` | No llamar al modelo; `SCORE_NOT_EVALUATED` / `NO_CHAT` | No llama al modelo y publica `SCORE_NOT_EVALUATED` / `NO_CHAT`, sin nota (rama sin mergear) |
| Solo interacciones `unavailable` | `SCORE_NOT_EVALUATED` / `NO_USABLE_TUTOR_RESPONSE` | `SCORE_NOT_EVALUATED` / `NO_USABLE_TUTOR_RESPONSE`, sin llamar al modelo (rama sin mergear) |
| Mezcla de utilizables y `unavailable` | Evaluar lo utilizable, sin penalizar fallas del servicio | Evalúa lo utilizable; los turnos `unavailable` no van al modelo (rama sin mergear) |
| Evidencia incompleta por falla de persistencia | Tema 05 retiene el cierre y alerta; no envía `[]` | No aplica a T07 |

## 6. Resultado sin nota: `SCORE_NOT_EVALUATED` (propuesto)

- **Estado:** propuesto por Tema 05, aceptado por Tema 07 como propuesta. **Tema 05 ya lo consume** (su PR #134,
  mergeada en su `develop`). **`llm-service` lo publica en la rama `feature/evaluador-resultado-sin-nota` (AsyncAPI 8.3.0), pendiente de
  merge.** Un intento que ya cerró sin nota no se vuelve a evaluar ni a publicar.
- Payload: `attempt_id`, `course_cohort_id`, `learner_id`, `reason` (`NO_CHAT` | `NO_USABLE_TUTOR_RESPONSE`).
  Sin `score`, `dimensions` ni `retry_from`.
- Sin reintentos. Mismo envelope, productor `tema-07-llm-service`, key `attempt_id` y headers que los demás `SCORE_*`.
- Tema 05 lo conserva como `NOT_EVALUATED`: no es cero ni pendiente. Su efecto en la nota global depende de Tema 03.
- No se agrega un motivo terminal a `SCORE_DEFERRED`: ese evento significa que Tema 07 va a reintentar.

## 7. Lo que no viaja

`expected_solution`, tests ocultos, prompts, tokens, `risk_level`, workspace, telemetría ni datos personales. El
código que el alumno escribió dentro de un mensaje sí forma parte de ese mensaje.

## 8. Piloto: límites y pendientes de ratificación

| Concepto | Estado |
|---|---|
| 200 turnos, 4000 puntos de código por turno | Aceptado por ambos como valores del piloto. **`llm-service` no los valida hoy** |
| 512 KiB por evento | Aceptado como límite del piloto. `llm-service` no configura límites de Kafka; rigen los del cliente y del broker (Tema 11). Sin medir |
| Presupuesto de 30 s por evaluación | **Retirado por Tema 05.** Hoy hay 8 s por llamada al modelo y ningún tope total |
| Retención de 30 días de dead-letter, borrado en 72 h | **No acordado.** Ver [registro](../../registro/2026-10-09-g03-evaluador-us-4463.md) |

## 9. Pendientes y dueños

| Qué | Dueño |
|---|---|
| Mergear la lectura de `outcome` (hecha en la rama) | Tema 07 |
| Mergear `SCORE_NOT_EVALUATED` (hecho en la rama, AsyncAPI 8.3.0) y compartir commit y ejemplos con Tema 05 | Tema 07 |
| Leer `challenge_id` como dato requerido y mapear cohorte → curso | Tema 07 (y Tema 05 para el dato) |
| Validar los límites del piloto | Tema 07 / Tema 05 |
| Retener snapshots vacíos o solo `unavailable` mientras T07 no publique `SCORE_NOT_EVALUATED` | Tema 05 (protección de transición pendiente en T05; ver §3 de su confirmación) |
| Recuperación de cierres sin evento | Tema 05 (implementada en su PR #134, desactivada por defecto) |
| Contexto, rúbrica por desafío y destino de la nota | Tema 03 (sin contrato) |
| Retención, borrado, cifrado y ACL | Plataforma |
| Prueba conjunta | Ambos; sin fecha |
