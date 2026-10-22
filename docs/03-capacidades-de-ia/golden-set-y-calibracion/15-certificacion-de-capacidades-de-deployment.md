# Certificación de capacidades de deployment para calibración por draft

## Qué resuelve

`POST /api/llm/courses/{courseId}/calibration-drafts/{draftId}/runs` exige que el deployment elegido
tenga una **ventana de contexto certificada** almacenada en
`llm.model_deployments.capabilities`. Hasta ahora sólo existía el **lector**
(`JdbcProviderCapabilityAdapter`) y ningún **escritor**: cualquier modelo nuevo nacía con
`capabilities = {"kind":"chat"}` y la calibración fallaba con `503 PROVIDER_LIMITS_UNAVAILABLE`
(enmascarado por el API Gateway). Este cambio agrega el escritor y traduce el error a `409` con un
mensaje accionable.

## Diseño

- **Fuente de verdad:** el catálogo `/models` del proveedor. No hay tablas de modelos ni ventanas
  hardcodeadas (`AC-4`).
- **Descubrimiento:** los adapters publican `context_window_tokens` en `ModelDescriptor.metadata`
  cuando el proveedor lo informa: `context_window` (Groq) o `context_length` (OpenRouter y
  compatibles), `inputTokenLimit` (Gemini); el proveedor fake publica un valor de demostración.
  Anthropic no lo publica y **queda sin certificar a propósito**.
- **Snapshot certificado** (merge JSONB, preserva `kind` y claves existentes):

```json
{
  "kind": "chat",
  "context_window_tokens": 131072,
  "tokenizer_id": "jtokkit:cl100k_base",
  "snapshot_version": "deployment-capabilities/1",
  "signature": "sha256:<hex>",
  "observed_at": "2026-10-22T05:30:00Z"
}
```

`tokenizer_id` identifica al tokenizer que realmente cuenta (`ContextBudgetEstimator`):
`jtokkit:cl100k_base` para los modelos que el estimador cuenta exacto y `utf8-codepoint/4` para el
resto. `signature` es un **sello de integridad reproducible** sobre el payload canónico (no es una
firma criptográfica del proveedor). `model_version` no se modifica nunca.

- **Worker de reconciliación** (`DeploymentCapabilityRefreshWorker`): corre fuera del request, en
  lane propio, certifica lotes acotados de deployments `kind='chat'`, no archivados, de credenciales
  `ACTIVE` y a los que les falta algún campo. Es idempotente y apto para varias instancias.
- **Errores accionables:** sin snapshot, el POST del draft run responde `409`
  `PROVIDER_LIMITS_UNAVAILABLE`; sin deployment evaluador elegible, `409`
  `CALIBRATED_PROVIDER_UNAVAILABLE`.

## Configuración

```yaml
llm:
  providers:
    capability-refresh:
      enabled: ${LLM_PROVIDER_CAPABILITY_REFRESH_ENABLED:true}
      initial-delay-ms: ${LLM_PROVIDER_CAPABILITY_REFRESH_INITIAL_DELAY_MS:30000}
      interval-ms: ${LLM_PROVIDER_CAPABILITY_REFRESH_INTERVAL_MS:300000}
      batch-size: ${LLM_PROVIDER_CAPABILITY_REFRESH_BATCH_SIZE:5}
      failure-backoff-ms: ${LLM_PROVIDER_CAPABILITY_REFRESH_FAILURE_BACKOFF_MS:1800000}
```

## Verificación

```sql
select id, model_id, capabilities
from llm.model_deployments
where capabilities ? 'context_window_tokens';
```

Tras el deploy, en ≤ 30 s el primer tick certifica los deployments existentes; reintentar "Iniciar
calibración" sobre el mismo draft debe responder `202`.

## Limitaciones conocidas

- Los proveedores que no publican ventana de contexto (Anthropic, `api.openai.com`) quedan sin
  certificar y responden `409` con mensaje accionable; el alta manual auditada de límites es una
  historia aparte.
- Cada deployment no certificable se reintenta cada `failure-backoff-ms` por instancia, de modo que
  se auto-cura si el proveedor empieza a publicar el dato.
- `signature` no verifica criptográficamente al proveedor; si se exige firma real, sería Vault
  Transit en otra historia.
- Sin cambios de esquema, contratos OpenAPI ni DTOs.
