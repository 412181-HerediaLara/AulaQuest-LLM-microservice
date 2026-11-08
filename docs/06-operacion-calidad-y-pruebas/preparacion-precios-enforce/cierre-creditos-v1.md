# Créditos V1: paquete previo al gate, despliegue y E2E

Estado: preparación local. No acredita el catálogo ni la cadena de candidatos actuales del servidor; no autoriza SQL, recreación, flags ni gasto. Esta guía complementa [el E2E administrativo](../creditos-e2e-operativo.md), [OPERATIONS.md](../../../labs/credits/OPERATIONS.md) y la [cota Groq](model-context-groq.md). La matriz y sus UUID del 03/11 son históricos.

## Circuito verificado en el código

| Actor/etapa | Entrada y autorización | Resultado económico |
| --- | --- | --- |
| ADMIN | `PUT /api/llm/admin/courses/{C}/ai-budget`, `llm.budget-admin.write`, organización delegada | Bolsa absoluta USD versionada. Un total idéntico no añade versión; no puede bajar de lo asignado/comprometido. |
| PROFESOR | `GET /api/llm/courses/{C}/ai-budget/credits`, `llm.budget.read` y docencia activa | Bolsa distribuible, no saldo del alumno. |
| PROFESOR | `PUT /api/llm/courses/{C}/ai-budget/students/{S}/credit-allocation`, `llm.budget.write`, `can_write`, matrícula activa y `Idempotency-Key` | Asignación absoluta de Créditos; replay no suma. |
| PROFESOR | `POST /api/llm/courses/{C}/ai-budget/students/{S}/top-ups/credits`, mismos permisos y clave | Recarga incremental; replay conserva el asiento. |
| ALUMNO | `GET /api/llm/me/ai-consumption` y `/history`, `llm.my-budget.read` y matrícula propia | Saldo e historial solo de la identidad autenticada; el alumno no selecciona `student_id`. |
| TUTOR | `POST /api/llm/tutor/interactions`, `llm.conversation.write`, `Idempotency-Key` y `requireLearner` | Cotiza antes de abrir cuenta; reserva un sobre; registra usage físico y liquida; replay no despacha. |

El Tutor normal puede ejecutar **MODERATOR** (clasificador activo), **EMBEDDING** (retrieval activo) y **TUTOR**. El material se busca en paralelo con la clasificación. Un bloqueo temprano puede evitar la respuesta TUTOR, pero la admisión cotiza las etapas potenciales. El inventario histórico tenía embeddings ONNX local, excepción no facturable que exige revalidar deployment/credencial/`ProviderAvailabilityPort`; un embedding externo alcanzable requiere precio y binding propios y no puede copiar `MODEL_CONTEXT` de chat. El Tutor puede usar principal o respaldo, y una key personal puede desviar el intento; revalidar cadena, activaciones personales y presupuesto de fallback antes de la cohorte de prueba. `TutorEconomicBudgetIT` ya ejecuta ADMIN → PROFESOR asignación/recarga → ALUMNO saldo → reserva durante Tutor → clasificador, retrieval y respuesta → liquidación/historial/replay con HTTP local y PostgreSQL efímero. No prueba una cuenta Groq ni una sesión de la plataforma.

La cotización de `MODEL_CONTEXT` solo acepta `https://api.groq.com/openai/v1`, `openai/gpt-oss-120b` o `openai/gpt-oss-20b`, `max-input-tokens: 131072`, deployment/credencial/huella/source iguales y `outputMaximum <= max-output-tokens`. `candidateMaximum`, `stageMaximum` y `quote` reservan con los máximos del binding. Los bytes UTF-8 más 128 siguen como filtro de admisión local, no como base del costo. `BYTE_BPE` mantiene su comportamiento previo. Un 400/413 o fallo de red sin usage queda `EXPOSED` con reserva retenida; una respuesta exitosa sin usage completo tampoco se liquida por estimación. El cargo solo se confirma y libera sobrante con tokens facturables reportados. La nota de cota enumera la garantía externa aún no documentada para rechazos potencialmente facturables.

## Catálogo y bindings: completar después del deploy

La [propuesta](catalogo-propuesto.json) documenta tarifas públicas candidatas, **no** tarifas aprobadas de la cuenta: 120B USD/1000 entrada `0.000150`, salida `0.000600`; 20B entrada `0.000075`, salida `0.000300`. `effective_from` y aprobación siguen vacíos. `AiModelPriceRepository.findSnapshot` selecciona la última fila del mismo provider/model con `effective_from <=` instante; su source es `ai_model_price:{id}`. El catálogo plano no distingue credencial, tier ni descuento de caché. El dueño de las cuentas debe aprobar modalidad, tratamiento de caché/razonamiento, moneda, importes, UUID y fecha efectiva antes de generar SQL.

Inventario autorizado, limitado a la base **propia** `llm`, antes de completar un archivo externo de bindings:

```sql
-- SELECT de preparación; no ejecutar en esta etapa.
SELECT id, provider, model, usd_per_1k_input, usd_per_1k_output, effective_from
FROM llm.ai_model_price
WHERE provider = 'openai-compatible'
  AND model IN ('openai/gpt-oss-120b', 'openai/gpt-oss-20b')
ORDER BY model, effective_from DESC;

SELECT d.id, d.model_id, d.state, d.credential_id, c.provider_key, c.state AS credential_state
FROM llm.model_deployments d
JOIN llm.provider_credentials c ON c.id = d.credential_id
WHERE c.provider_key IN ('openai-compatible', 'onnx-local')
ORDER BY c.provider_key, d.model_id, d.id;
```

Contrastar además la cadena TUTOR (principal y backups), la asignación MODERATOR, activaciones de keys personales, retrieval/EMBEDDING y el máximo de salida efectivo en la configuración del proceso. Obtener `baseUrl` de la **configuración pública** efectiva de cada credencial sin volcar JSON completo ni secretos; calcular su SHA-256 con `ProviderCostQuotes.configurationFingerprint` sobre ese mapa, no sobre `.env`, JSON crudo ni API key. Revalidar estado ACTIVE, `credential_id` efectivo, modelo exacto y source seleccionado. Una credencial habilitada no acredita cuota ni permiso remoto del modelo. La [plantilla de cuatro roles](../../../labs/credits/economy-prices.template.yaml) tiene UUID/huellas deliberadamente inválidos; eliminar roles no alcanzables y añadir cualquier otra etapa facturable real. ONNX local solo se omite si se demuestra su excepción no facturable.

Completar una **copia externa** del catálogo tras aprobar sus valores. `python3 -B labs/credits/catalog.py /ruta/externa/catalogo.json` valida sin conexión; `--emit-sql --proposal-reference REFERENCIA` emite SQL de propuesta sin ejecutarlo. `effective_from=null` falla intencionalmente. Después de una carga humana autorizada, repetir los SELECT anteriores y vincular cada binding al UUID **efectivamente seleccionado**, no al UUID propuesto si difiere. No hay endpoint de carga de precios.

## Perfil de activación, composición e imagen

Revisar conjuntamente, sin aplicar aún: `LLM_GATEWAY_ECONOMY_INDIVIDUAL_MODE=ENFORCE`, `OBSERVATION_ENABLED=true`, `CHARGING_ENABLED=true`, `BALANCE_PROTECTION_ENABLED=true`, `RECOVERY_ENABLED=true`, `ENABLED_FUNCTIONS=TUTOR`, `INDIVIDUAL_COHORTS={C}` (una UUID aprobada), `INDIVIDUAL_INITIAL_ALLOCATION_USD={importe aprobado}`, `INDIVIDUAL_MINIMUM_AVAILABLE_USD={mínimo aprobado}`, `INDIVIDUAL_ACTIVATION_CUTOFF={T UTC prospectivo}` y `INDIVIDUAL_ACTIVATION_REFERENCE={referencia estable}`. Mantener multidomain vacío, B8/v2 apagados y credential-availability en su baseline. `MODEL_CONTEXT` vive solo en los bindings externos; no es un flag global. Observación, recovery y recreación tienen efecto sobre todo el proceso, aunque ENFORCE se limite a C. Exigir saldo disponible >= mínimo + sobre antes de admitir el turno.

El servidor observado el 07/11 ejecutaba `compose.server.yaml` para `llm-service`; la etiqueta de `mesh-client` incluía además `compose.wave.override.yaml`. No añadir ese overlay a ciegas: cotejar etiquetas y variables efectivas antes de construir el diff, pues cambia variables de `llm-service`. Generar el import mediante `config_overlay.py` desde el JSON resuelto de **todas** las capas vigentes; preserva `SPRING_CONFIG_IMPORT` y agrega `file:/etc/llm/economy-prices.yaml`. Montar el archivo externo con `labs/credits/compose.economy.yaml`. En toda operación futura usar `docker compose -p llm-service -f compose.server.yaml` más cada overlay confirmado, el económico y el import generado, en el mismo orden revisado. `config --quiet` precede cualquier recreación. Nunca usar `down`, `--build` ni reiniciar postgres/mesh para este cambio. El rollback detiene nuevas admisiones con OFF/charging=false/functions vacío, recrea solo `llm-service` y mantiene observation/protection/recovery mientras haya reservas o intentos `EXPOSED`; no revierte cargos ni asignaciones.

Comandos preparados **para revisión posterior**, desde el directorio del despliegue. El caso base observado para `llm-service` tenía solo `compose.server.yaml`; no ejecutar si la lista de overlays vigentes, el archivo externo o el digest siguen pendientes. Usar los mismos argumentos en `config`, `up` y rollback:

```bash
# Requiere un archivo externo aprobado; nunca mostrar config resuelto.
docker compose -p llm-service -f compose.server.yaml \
  -f labs/credits/compose.economy.yaml -f /ruta/externa/imports-aprobables.json config --quiet
docker compose -p llm-service -f compose.server.yaml \
  -f labs/credits/compose.economy.yaml -f /ruta/externa/imports-aprobables.json \
  up -d --no-deps --no-build --pull never --force-recreate llm-service
# Rollback: restaurar en el entorno aprobado OFF/charging=false/functions vacío
# y el tag previo; preservar imports, recovery, protection y observation si hay EXPOSED.
# Revalidar la composición completa antes de recrear solo llm-service.
docker compose -p llm-service -f compose.server.yaml \
  -f labs/credits/compose.economy.yaml -f /ruta/externa/imports-aprobables.json \
  config --quiet
docker compose -p llm-service -f compose.server.yaml \
  -f labs/credits/compose.economy.yaml -f /ruta/externa/imports-aprobables.json \
  up -d --no-deps --no-build --pull never --force-recreate llm-service
```

El bloque muestra el caso base observado para `llm-service`; **si existen overlays adicionales para ese servicio, agregar sus `-f` en todas las líneas antes de aprobarlas**. El diff de flags, la composición efectiva y la imagen previa deben estar archivados antes del primer `up`. `config_overlay.py` solo compone imports: los flags y el tag deben cambiarse por el procedimiento de entorno aprobado y comprobarse sin imprimir secretos.

El workflow `.github/workflows/build-and-push.yml` publica GHCR **solo desde main**. Tras integrar esta rama y pasar el gate, fijar el commit completo `COMMIT`, construir desde ese checkout mediante el `Dockerfile` versionado, etiquetar con SHA inmutable, registrar ID/digest de la imagen y SHA-256 del JAR, y publicar por el procedimiento humano aprobado. Confirmar que el tag referenciado por `LLM_IMAGE_TAG` resuelve al digest verificado antes de recrear `llm-service`. No inferir imagen de un merge en develop. Registrar imagen y composición previas, respaldo recuperable, health/Flyway/Eureka/Gateway después del cambio y una ruta de rollback a la imagen anterior. Ningún build o despliegue se ejecuta en esta etapa.

Preparación trazable para la ventana futura: `COMMIT=$(git rev-parse HEAD)` sobre el commit ya integrado y verificado; `docker build --label org.opencontainers.image.revision="$COMMIT" -t "ghcr.io/2026-p4-be/tpi-llm:$COMMIT" .`; registrar `docker image inspect` (ID y digest), el SHA-256 del JAR de la imagen y el digest tras publicación humana. El `Dockerfile` ya compila el JAR; no cambiar el tag por `develop` mutable ni asumir que la acción de GHCR lo publicará desde develop.

## Secuencia real tras autorización

Necesarios por canal autorizado: C exclusiva, S matriculado, P activo con `can_write`, ADMIN de la organización, sesiones auténticas y permiso efectivo, intento `attempt_id` y desafío `challenge_id` reales, cadena de modelos/credenciales y precios vigentes, import/imagen/digest, corte T, importes y gasto máximo aprobados. No crear identidades, cohortes ni intents por SQL; no fabricar headers de identidad. Usar siempre API Gateway, `X-Request-Id`, `traceparent` e `Idempotency-Key` UUID nueva por escritura; conservar la misma clave en replay.

1. ADMIN `GET /api/llm/admin/consumption/credit-policy`; fijar bolsa con `PUT /api/llm/admin/courses/{C}/ai-budget`, body `{"total_usd":"{B_USD}","reason":"{MOTIVO_APROBADO}"}`; repetir mismo total y comprobar versión estable.
2. P `GET /api/llm/courses/{C}/ai-budget/credits`; `PUT /api/llm/courses/{C}/ai-budget/students/{S}/credit-allocation`, body `{"credits":"{A_ENTEROS}","reason":"{MOTIVO_APROBADO}"}`; luego `POST /api/llm/courses/{C}/ai-budget/students/{S}/top-ups/credits`, body `{"credits":"{R_ENTEROS}","reason":"{MOTIVO_APROBADO}"}`. A/R deben ser enteros positivos múltiplos de 10. Replay con las mismas claves, sin segunda asignación/recarga.
3. S `GET /api/llm/me/ai-consumption?course_cohort_id={C}` y `GET /api/llm/me/ai-consumption/history?course_cohort_id={C}&view=MOVEMENTS&limit=20`. P y ADMIN cotejan por sus rutas de `creditos-e2e-operativo.md`. Guardar saldo inicial, no prompts ni tokens.
4. Sin otras llamadas ni escrituras administrativas de C durante la medición, y tras imagen, catálogo, bindings y ENFORCE aprobados: una consulta breve `POST /api/llm/tutor/interactions` con `Idempotency-Key`, body `{"attempt_id":"{INTENTO_REAL}","challenge_id":"{DESAFIO_REAL}","course_cohort_id":"{C}","learner_id":"{S}","message":"{CONSULTA_APROBADA}","risk_level":"low"}`. Respetar la ruta y sesión reales de la plataforma; no repetir llamadas pagas para obtener evidencia.
5. Registrar correlación sanitizada, candidatos y etapas ejecutadas, snapshot de precio por intento, reserva inicial, `prompt_tokens`/`completion_tokens` reportados, liquidación, sobrante liberado, saldo e historial posteriores. Verificar `saldo_inicial - saldo_final = cargo_estudiantil` en Créditos; el costo físico separado puede diferir. Replay de la misma clave y body no debe crear otro intento ni débito. Si falta usage o falla transporte, esperar reserva retenida/`EXPOSED`, no un saldo final calculado ficticiamente.

Ejemplo **solo aritmético**, sin usuarios ni precios aprobados: B=USD 10, A=100000 Créditos, R=1000 Créditos; saldo previo=101000 Créditos. Con tarifas públicas candidatas, TUTOR 120B y MODERATOR 20B, 512 tokens máximos de salida cada uno y EMBEDDING ONNX no facturable, el sobre es USD `0.02995200` = `2995.200` Créditos. Un turno hipotético con usage reportado de 100 entrada/50 salida en cada chat costaría USD `0.00006750` = `6.750` Créditos; saldo final `100993.250` Créditos y reserva sobrante liberada. El cálculo real usa exclusivamente los usage y snapshots observados; si cambian candidatos, tarifa, límite o etapas, recalcular el sobre antes de aprobar B/A/R y gasto.

## Condiciones que siguen externas

Faltan inventario actual de catálogo/candidatos/huellas y confirmación de cuentas/tarifas, C/S/P/ADMIN y sesiones, importes/corte/referencia, imagen integrada y ventana/rollback aprobados. Groq no documenta aquí la gratuidad universal de 400/413; el ledger retiene la obligación incierta. Estos faltantes no autorizan activar ENFORCE ni gastar. El gate final se hará una sola vez después de la revisión de la PR y de la autorización del usuario.

La PR #439 está integrada en esta rama desde el merge `7c75dec56`. Git omitió el commit local con el comentario PMD idéntico. En `GatewayPhysicalAccounting` se conservaron tanto la propagación de organización de #439 como `requireReportedUsage` de `MODEL_CONTEXT`. La revisión de la PR y las pruebas focalizadas preceden al gate único; no se modificó el worktree de #439.
