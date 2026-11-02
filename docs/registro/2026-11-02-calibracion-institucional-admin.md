# Calibración institucional armada por el admin (P8)

Fecha: 2026-11-02. Épica «#345 / G03 — Evaluador». Responsable: Lucas Quevedo Jaime.
Rama: `feature/rubric-authoring-plataforma` (desde `develop`, después del PR #380).

## Decisión anterior

`rubric-authoring` solo existía bajo `/courses/{courseId}`: el ADMIN necesitaba un curso y guardaba un pack de
ese curso. No había forma de producir la plantilla institucional con las 3 opciones del profesor.

## Regla vigente (decisiones de Lucas)

1. **Dimensiones:** la plantilla institucional que arma el admin admite 1..N (5 por defecto en el front). Se guarda
   como familia `PLATFORM` sin curso, versión `MODULAR_CUSTOM` con `rubric_custom_dimensions`, que la corrida
   institucional ya sabe leer. No hizo falta tocar `rubric_dimension_v2` ni `valid_reference_scores` (V115).
2. **Presupuesto:** uno de plataforma. Los trabajos del admin van al curso-cohorte simbólico
   `00000000-0000-0000-0000-000000000000`; `llm.platform-ai.enabled` (apagado) habilita el gasto y
   `llm.platform-ai.monthly-job-limit` (50) topea los pedidos del mes: 429 `LLM_PLATFORM_BUDGET_EXCEEDED`.
3. **Rige para todos los cursos:** cada curso ve la oferta (`GET /courses/{id}/institutional-calibration/offer`)
   y su docente la acepta o rechaza (`PUT .../decision`); queda en `llm.course_institutional_adoption` (V208).

Rutas nuevas, solo ADMIN (`llm.rubric-template.write`), mismos esquemas que las del curso:
`/admin/rubric-authoring/{prompt-previews, external-templates, external-validations, preflights, proposals, lock,
confirmations}` y `/admin/rubric-templates/{versionId}/golden-set-confirmations`. La confirmación, en una
transacción, publica la plantilla, publica el golden set institucional preparado para sus claves y lanza la
corrida con el modelo candidato. El perfil institucional pasa a ese par recién cuando la corrida termina en
`PASSED` (ver abajo). Misma `Idempotency-Key`, mismo resultado.

## Riesgos conocidos

- **El perfil se fija cuando la corrida pasa.** `CalibrationRunRepository.finish` promueve el par plantilla +
  golden set de una corrida institucional a perfil vigente solo si queda en `PASSED`. Una corrida fallida deja el
  perfil anterior; una corrida más vieja que otra ya encolada o aprobada no lo pisa; los días de expiración del
  perfil se conservan. Mientras la primera corrida está en cola no hay perfil: los cursos no ven oferta y
  `golden-set-confirmations` no puede agregar casos a esa plantilla (409 `LLM_INSTITUTIONAL_OFFER_STALE`).
- **Casos nuevos solo para la plantilla vigente.** `golden-set-confirmations` responde 409
  `LLM_INSTITUTIONAL_OFFER_STALE` si la plantilla no es la del perfil vigente; así una versión vieja no reapunta el
  perfil ni cambia la oferta de todos los cursos.
- **Misma `Idempotency-Key`, otro pedido.** Repetir una clave con otro bundle (otras claves de dimensión) o, al
  crear una plantilla nueva, con otro nombre responde 409 `LLM_IDEMPOTENCY_KEY_REUSED`; no se compara el prompt.
- **Nombres de plantilla.** `nameTaken` toma un `pg_advisory_xact_lock` por nombre, así dos pedidos con el mismo
  nombre no crean la familia a la vez. No hay test de concurrencia.

- **Reintentos y presupuesto.** Repetir una `Idempotency-Key` de preflight o propuesta devuelve el trabajo ya
  encolado y no consulta el tope mensual; solo una clave nueva se corta con 429.
- **Decidir sobre la plantilla vigente.** `PUT .../decision` lee el perfil con `FOR SHARE`, así que no puede
  reapuntarse mientras se guarda la decisión.
- **Modelo candidato.** Se valida antes de escribir (409 `LLM_CALIBRATION_TARGET_NOT_SELECTED`); no se crea nada.
- **`course_institutional_adoption.curso_cohorte_id`** repite `course_id` a propósito: es la clave de partición que
  exige la plataforma en cada fila.

## Pendiente

- Índice único parcial por nombre en las familias `PLATFORM` (requiere una migración nueva; falta aprobación).
- Comparar también un hash del contenido al repetir una clave de `confirmations` (requiere guardarlo: columna nueva).
- Que `ACCEPTED` cambie con qué rúbrica/evaluador se corrige el curso (hoy solo se registra la decisión).
- `LLM_RUBRIC_DUPLICATE_CONTENT` no se aplica todavía entre plantillas institucionales.
- `./mvnw verify` no se corrió en esta rama (pedido de Lucas).
