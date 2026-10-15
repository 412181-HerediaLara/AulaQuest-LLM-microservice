# Evento de resultado de calibración PAR-14 en `llm.events`

`llm-service` pasa a publicar el resultado de cada corrida de calibración por el outbox
transaccional `llm.event_outbox`. Una corrida emite exactamente un hecho: `CALIBRATION_APPROVED`
(cumple PAR-14) o `CALIBRATION_OUT_OF_TOLERANCE` (no lo cumple). El payload (snake_case) es
`calibration_run_id`, `course_id`, `deviation_metric` (MAE absoluto del score final),
`dimension_deviations` (mayor desvío absoluto entre casos, por dimensión) y `occurred_at`; la
`message_key` es `course_id`. El `event_id` es determinista por corrida y tipo de evento, de modo
que una reentrega colisiona en el outbox (`on conflict (event_id) do nothing`).

Los desvíos viajan en valor absoluto. `CALIBRATION_SUSPENDED` sigue siendo la expiración de una
activación (rúbrica, golden set, skills o vencimiento), no un desvío de PAR-14, y no se repurpone.
El cierre de la corrida y la inserción en el outbox ocurren en la misma transacción; el adaptador
exige una transacción de llamador (`MANDATORY`). No hay migración de base de datos: se usa
`llm.event_outbox` y los datos ya persistidos.

Es un cambio aditivo del AsyncAPI (v9.5.0): completa el payload antes "pendiente" y marca las
operaciones `publishCalibrationApproved`/`publishCalibrationOutOfTolerance` como `implemented`; no
toca el envelope ni los payloads existentes. Responde la issue #110 de Tema 11 (Notificaciones).
La evidencia son la prueba unitaria del cálculo del desvío por dimensión y la prueba de integración
PostgreSQL del outbox (transacción obligatoria, rollback, idempotencia y payload contra el
contrato).
