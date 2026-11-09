# Cota económica `MODEL_CONTEXT` para Groq GPT-OSS

`MODEL_CONTEXT` se admite solo para `openai/gpt-oss-120b` y `openai/gpt-oss-20b` mediante la base URL literal `https://api.groq.com/openai/v1`. Cada binding requiere `max-input-tokens: 131072`, su credencial y huella efectivas, y un `price-source` del catálogo vigente. Para el recorrido TUTOR/MODERATOR sin override, el valor de salida propuesto es `max-output-tokens: 512`; cualquier override mayor se rechaza antes del despacho. `BYTE_BPE` conserva su validación anterior para los demás bindings.

La [API de Groq](https://console.groq.com/docs/api-reference) limita los tokens generados por `max_tokens` y la suma de entrada y generación por la ventana del modelo. Las [fichas de 120B](https://console.groq.com/docs/model/openai/gpt-oss-120b) y [20B](https://console.groq.com/docs/model/openai/gpt-oss-20b) fijan esa ventana en 131072. La [especificación oficial del SDK](https://github.com/groq/groq-typescript/blob/main/src/resources/completions.ts) incluye `reasoning_tokens` dentro de `completion_tokens_details`, desglose de `completion_tokens`. Para una inferencia aceptada, `I <= 131072` y `O <= M`, incluido el razonamiento. Con tarifas no negativas `rI` y `rO` por millar, la reserva `ceil_8((131072*rI + M*rO)/1000)` cubre el cargo. El cálculo existente usa el máximo del binding; los bytes UTF-8 más 128 son solo un filtro local adicional, nunca la demostración financiera.

Un rechazo HTTP 400/413 sin `usage` no se interpreta como costo cero: el intento queda expuesto y su reserva sigue retenida. Lo mismo sucede ante un fallo de red. Una respuesta exitosa de `MODEL_CONTEXT` sin ambos conteos reportados conserva el uso desconocido o parcial; nunca se liquida por la estimación local. El ledger solo libera el sobrante con uso completo conocido; el replay conserva la idempotencia. Groq no documenta aquí si todo rechazo por contexto/tamaño es gratuito: antes de afirmar una garantía contractual para *todos* los rechazos hace falta confirmar que todo intento facturado en este endpoint/modelos tiene `prompt_tokens <= 131072`, o que esos rechazos no se facturan. Los precios, vigencia, URL, huella y permisos efectivos requieren revalidación operativa antes de ENFORCE.

## Intentos `EXPOSED` sin usage

El worker `GatewayEconomicRecoveryWorker`, si `recovery-enabled=true`, revisa por defecto cada 30 segundos los hechos físicos, leases lógicos y solicitudes `PROVIDER_COST` vencidas. El plazo de una solicitud se limita a cinco minutos. Al vencer, `recoverRequests` cierra la posibilidad de nuevos despachos y libera solo el sobre que nunca llegó a un intento; `EconomicRecovery` marca `UNKNOWN` un intento autorizado sin respuesta. **Ninguno de esos pasos libera la reserva de un intento expuesto ni fija su costo.** El plazo de cinco minutos no es un plazo de liberación del dinero.

El único cierre automático de esa retención es recibir evidencia posterior con ambos conteos facturables: `record` liquida el cargo real, devuelve el sobrante y confirma la operación. El replay de la solicitud no reenvía la llamada. `EconomicRecovery.reconcile` solo acepta operaciones `FIXED` y la recuperación automática nunca libera dinero `EXPOSED`; no se debe liberar la reserva por tiempo, HTTP 400/413 o ausencia de respuesta. Varias fallas pueden agotar el saldo disponible del alumno aunque no se haya confirmado un débito.

### Resolución administrativa (V224)

Desde V224, un ADMIN humano (permiso `llm.budget-admin.write`, ningún servicio) puede cerrar una operación `PROVIDER_COST` que quedó `EXPOSED` sin conteos con `POST /api/llm/courses/{course_cohort_id}/ai-budget/exposures/{operation_id}/resolutions` (`Idempotency-Key` obligatoria; body `decision=INSTITUTIONAL_LOSS`, `expected_generation`, `reason`, `evidence_reference`). La decisión:

- libera la retención como **pérdida o riesgo asumido por la institución**: no crea consumo para el alumno ni afirma que el proveedor no facturó;
- exige request cerrada, lease vencido, todos los intentos en estado terminal (`OBSERVED`/`UNKNOWN`), ningún conteo conocido y la generación observada; con usage conocido corresponde liquidar la evidencia;
- queda registrada una sola vez en `llm.gateway_economic_exposure_resolutions` (append-only: actor, motivo, evidencia, correlación, importe liberado), con evento `INSTITUTIONAL_LOSS_RESOLVED`, cierre `RELEASED` con referencia `institutional-loss:<id>` y auditoría `economy.exposure.institutional-loss` en la misma transacción que libera el dinero;
- conserva intacto el intento físico (`ai_call_log`) y su incertidumbre; una evidencia tardía se registra como hecho, pero nunca genera un débito posterior al alumno (guarda en código y trigger en base limitado a débitos, `delta_usd > 0`);
- verifica que la cohorte sea de la organización del ADMIN (`X-Organization-Id`); otra organización recibe 404;
- es idempotente (misma clave → misma resolución, `replay=true`, sin volver a auditar) y concurrente-segura (una sola resolución por operación; la evidencia tardía y la resolución se serializan con el lock del balance del intento); la proyección TRACKING/MANAGED y `credit_positions_match` se mantienen;
- los rechazos 409 informan `params.reason`: `NOT_EXPOSED`, `STALE_GENERATION`, `IN_FLIGHT`, `USAGE_KNOWN` o `IDEMPOTENCY_CONFLICT`.

Antes de usarla, el responsable operativo de `llm-service` debe identificar el intento y contrastarlo con la evidencia de facturación disponible del proveedor; la referencia de esa revisión va en `evidence_reference`.

Esta nota complementa la [matriz histórica](matriz.md), que registra el inventario previo a `MODEL_CONTEXT`; no convierte sus bindings propuestos en configuración aprobada.
