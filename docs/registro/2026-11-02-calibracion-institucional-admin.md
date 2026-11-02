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
transacción, publica la plantilla, publica el golden set institucional preparado para sus claves, configura el
perfil institucional y lanza la corrida con el modelo candidato. Misma `Idempotency-Key`, mismo resultado.

## Pendiente

- Que `ACCEPTED` cambie con qué rúbrica/evaluador se corrige el curso (hoy solo se registra la decisión).
- `LLM_RUBRIC_DUPLICATE_CONTENT` no se aplica todavía entre plantillas institucionales.
- `./mvnw verify` no se corrió en esta rama (pedido de Lucas).
