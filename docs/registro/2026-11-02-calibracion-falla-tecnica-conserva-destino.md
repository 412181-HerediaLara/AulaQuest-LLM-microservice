# Una falla técnica de la calibración institucional no vacía el destino de calibración

Fecha: 2026-11-02. Épica «#345 / G03 — Evaluador». Responsable: Lucas Quevedo Jaime.
Rama: `fix/calibracion-falla-tecnica-conserva-destino` (desde `develop`).

## Qué pasaba

`RealCalibrationExecutor` sacaba al modelo de `calibration_target` ante **cualquier** falla de una corrida
institucional (T-658): un `PAR14_NOT_MET`, pero también un límite del proveedor (429), una credencial rechazada
(401), una dependencia caída o una excepción interna. Con el destino vacío, `CalibrationDraftService.startRun`
no encuentra modelo (`courseEvaluator(curso)` y luego `calibrationTarget()`) y responde 409
`CALIBRATED_PROVIDER_UNAVAILABLE` a la calibración de **cualquier curso**.

Observado el 2026-11-02: siete corridas institucionales seguidas fallaron por un límite de Groq, una key de
OpenRouter inválida y un error interno. Dejaron `calibration_target` en cero y el `POST
/courses/{id}/rubric-authoring/confirmations` de un curso respondió 409 aunque su rúbrica era válida.

Además, el log de la falla imprimía solo la clase de un `CodedException` (`cause=CodedException`), sin su código,
así que la causa real de la última corrida no se podía ver.

## Regla vigente

1. **Se mantiene** la exclusión del destino cuando el veredicto es de precisión (`settlePlatformOutcome` con
   `passed = false`, PAR-14 no cumplido). Es lo que documenta el registro del 2026-10-18.
2. **Se mantiene** la exclusión cuando el modelo respondió pero no en el formato pedido
   (`MALFORMED_MODEL_RESPONSE`): la falla es del modelo.
3. **Cambia:** una falla técnica (límite del proveedor, acceso denegado, conexión, dependencia o excepción
   interna) cierra la corrida como `FAILED` con su código de siempre, pero **deja el destino como estaba**.
4. **Log:** `CalibrationFailureReport.record` imprime el `code()` de un `CodedException` en `cause`. Sigue sin
   registrar el mensaje ni datos del pedido.

No cambia ningún contrato (OpenAPI/AsyncAPI), código de falla publicado, migración ni dependencia.

## Pruebas

- `CalibrationFailureReportTest`: solo `MALFORMED_MODEL_RESPONSE` culpa al modelo; el log lleva el código del
  `CodedException` y nunca su mensaje.
- `RealCalibrationExecutorTest`: un 429 en una corrida de plataforma no llama a `excludeFromCalibrationTarget`; una
  respuesta mal formada sí.
