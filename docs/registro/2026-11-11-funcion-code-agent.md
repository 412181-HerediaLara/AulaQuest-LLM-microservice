# Función `CODE_AGENT`: modelo propio del agente de código

Fecha: 2026-11-11. OpenAPI 4.76.0 -> 4.77.0 (aditivo). Migración V235.

## Qué cambia
Los niveles `ASSISTED` y `AGENT` de `POST /api/llm/assistant/steps` (Desafíos Prácticos) usaban `ModelFunction.TUTOR`:
mismo modelo, presupuesto, concurrencia y contabilidad que el tutor socrático. Ahora usan `CODE_AGENT` (clave `code_agent`),
un perfil de ejecución completo y separado. `SOCRATIC_TUTOR` sigue en `TUTOR`.

## Decisiones (D del plan; se omite D13, orquestación)
D1. Nombre `ModelFunction.CODE_AGENT`, clave `code_agent`, al final del enum.
D2. Perfil de ejecución propio (no solo selección de cadena).
D3. Asignación por curso igual que el Tutor (principal y 2 respaldos; la fila del curso reemplaza a la global), editada por ADMIN.
D4. Sin herencia del Tutor en ningún lado; sin modelo asignado = deshabilitado.
D5. Fila propia deshabilitada = deshabilitado.
D6. `ModelFunction.AGENT` (el `@agente`) no se toca.
D7. Sin key personal: el asistente corre con `systemKeyOnly=true`.
D8. V235 solo amplía dos CHECK; no siembra filas.
D9. OpenAPI 4.77.0 aditivo; `/assistant/steps` no cambia.
D10. Límite diario por defecto igual al del Tutor: 5000 llamadas / USD 10 (`LLM_GATEWAY_BUDGET_CODE_AGENT_MAX_CALLS`, `..._MAX_COST_USD`).
D11. Sin límite de tokens por alumno (fuera de alcance).
D12. Base `origin/develop`; la PR #487 se actualiza después.
D14. Prácticos sin cambios salvo necesidad probada.
D15. No existe `DELETE /model-assignments/code_agent` (como el Tutor); por curso sí hay `DELETE`.
Nota: todo error nuevo sale como 503 en `/assistant/steps` (ningún 429 nuevo para Prácticos).

## Paso de despliegue (crítico)
Al desplegar, ninguna organización tiene fila `CODE_AGENT`: el agente de código (`ASSISTED`/`AGENT`) queda deshabilitado
hasta que un ADMIN asigne su modelo (`PUT /api/llm/model-assignments/code_agent/candidates` o la tarjeta del front).
Prácticos recibe 503 (`ai-upstream-error`) mientras tanto. Asignar el modelo antes o junto con el despliegue.

## Riesgos residuales
1. Sin baja global de la asignación (como el Tutor).
2. La propuesta original de las ramas `feature/modos-por-funcion-*` usaba V226-V233 y dejaba pendiente la política para `CODE_AGENT`. Al integrar primero V234 y V235 de `develop`, las migraciones de modos quedaron entonces renumeradas a V236-V243 (M3 se difirió); ahora están en V245–V250 tras integrar V236 y V244 de `develop`; la API de política rechaza ahora `TEACHER_KEY_ONLY` para `CODE_AGENT` con 422.
3. El inventario de esa integración conservó V234 y V235 de `develop`; el inventario vigente agrega V236 y V244 de `develop` y conserva las migraciones de modos en V245–V250, con M3 fuera del despliegue.
4. `llm.gateway.tutor.{max-candidates,max-attempts,fallback-reserve-ms}` aplican a ambos perfiles.
5. El breaker propio aísla al Tutor del agente de código; cada uno descubre una caída por su cuenta.
6. Verificación E2E real (desktop -> Prácticos -> LLM) pendiente de una persona.
7. Timeouts del cliente (no es de este cambio): la PR #487 sube el timeout de AGENT a 90 s; el desktop y la extensión esperan 60 s sin streaming.
8. Deriva previa, solo reportada: `ProviderCredentialUsage` sin AGENT; inventario de autorización sin `DELETE /model-assignments/agent`; panel de consumo sin dominio `assistant`; sin pantalla de presupuestos del gateway.
