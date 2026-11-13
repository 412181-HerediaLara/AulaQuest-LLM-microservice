# Asistente: `guard_action` del filtro de salida

Fecha: 2026-11-12. Aditivo. Migración V236.

## Qué cambia
Cada paso de `POST /api/llm/assistant/steps` informa y registra qué hizo el filtro de salida con la respuesta:
`NONE`, `TRIMMED` (código enmascarado) o `SOLUTION_HIDDEN` (solución esperada reemplazada). Precedencia
`SOLUTION_HIDDEN` > `TRIMMED` > `NONE`. Un paso rechazado sin llamar al modelo es `NONE`.

- JSON: campo `guard_action` de primer nivel. SSE: campo del evento `end`.
- Base: `llm.assistant_step.guard_action VARCHAR(16)` nullable (V236). Los pasos anteriores quedan en NULL.
- El filtro (`AssistanceGuard`, `OutputAntiLeakGuard`, `AssistantStreamGuard`) no cambia: solo se expone su veredicto.
- Una respuesta idempotente guardada antes de este cambio se devuelve con `NONE`.

## Si otra rama toma V236
Renumerar la migración y actualizar los ITs de inventario (`GatewayEconomicUpgradeIT`, `CreditMarketChannelIT`).
