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
  hardcodeadas.
- **Descubrimiento:** los adapters publican `context_window_tokens` en `ModelDescriptor.metadata`
  cuando el proveedor lo informa: `context_window` (Groq) o `context_length` (OpenRouter y
  compatibles), `inputTokenLimit` (Gemini); el proveedor fake publica un valor de demostración.
- **Snapshot certificado** (merge JSONB): sólo escribe los campos que declara, así que preserva
  `kind` y cualquier otra clave existente de la fila.

```json
{
  "context_window_tokens": 131072,
  "tokenizer_id": "jtokkit:cl100k_base",
  "snapshot_version": "deployment-capabilities/1",
  "signature": "sha256:<hex>",
  "observed_at": "2026-10-22T05:30:00Z"
}
```

`tokenizer_id` identifica al tokenizer que realmente cuenta (`ContextBudgetEstimator`):
`jtokkit:cl100k_base` para los modelos que el estimador cuenta exacto,
`jtokkit:o200k_base:ordinary` para GPT-OSS y `utf8-codepoint/4` para el resto. `model_version` no se modifica nunca.

`signature` es un **checksum de integridad reproducible**, no una firma criptográfica: se calcula con
SHA-256 sobre campos que están en la misma fila, sin clave, así que cualquiera con escritura en
`model_deployments` puede recalcularlo, y el lector sólo verifica que no esté vacío. Conserva ese
nombre porque el lector vigente lo exige (`ProviderCapabilityPort.Attestation.signature`). Si se
necesita una garantía real (firma HMAC/Ed25519 con clave del Vault, verificada en el lector), es otra
historia: incluye gestión de claves y rotación.

- **Worker de reconciliación** (`DeploymentCapabilityRefreshWorker`): corre fuera del request, en
  lane propio (mismo patrón que `CalibrationRunWorker`, con `@PreDestroy`), certifica lotes acotados
  de deployments `kind='chat'`, no archivados, de credenciales `ACTIVE` y con algún campo faltante,
  inválido o **viejo**. Es idempotente y apto para varias instancias.
- **Recertificación por antigüedad:** un snapshot con `observed_at` anterior a `refresh-after-ms`
  (24 h por defecto) se vuelve a certificar, de modo que un alias del proveedor que cambie su ventana
  no deje el límite de contexto desactualizado.
- **Trazabilidad:** cada tick abre su propio contexto de correlación (un `X-Request-Id` nuevo y un
  `traceparent` raíz) en el MDC, igual que `CalibrationRunWorker`, para que una falla del catálogo
  quede correlacionada en los logs aunque no haya un request HTTP que la herede.
- **Errores accionables:** sin snapshot, el POST del draft run responde `409`
  `PROVIDER_LIMITS_UNAVAILABLE`; sin deployment evaluador elegible, `409`
  `CALIBRATED_PROVIDER_UNAVAILABLE`.

## Proveedores cubiertos y decisión explícita sobre el resto

| Proveedor / host | Publica ventana | Resultado |
|---|---|---|
| Groq (`context_window`) | Sí | Certificado |
| OpenRouter (`context_length`) | Sí | Certificado |
| Gemini (`inputTokenLimit`) | Sí | Certificado |
| fake (demo) | Sí | Certificado |
| OpenAI oficial (`api.openai.com`) | **No** (`/v1/models` no lo incluye) | **Sin certificar** |
| Anthropic | **No** (`/models` no lo incluye) | **Sin certificar** |
| Gateway institucional / compatibles locales | No se asume | **Sin certificar** salvo que publiquen el campo |

Los deployments de la última fila **quedan sin certificar a propósito** y la calibración por draft
responde `409 PROVIDER_LIMITS_UNAVAILABLE` con mensaje accionable (no se inventan límites, y una tabla
de modelos hardcodeada quedaría obsoleta sin aviso). El worker los reintenta cada `failure-backoff-ms`
(30 min) por si el proveedor empieza a publicar el dato, y sus logs los muestran como `skipped` con
`providerKey` y `modelId` para que se note.

**Camino previsto para cubrirlos** (no implementado acá): alta manual auditada de límites por
administrador, o un override por configuración versionado que declare ventana y tokenizer para
hosts/modelos concretos, con su propia evidencia y auditoría. Hasta entonces, la decisión es
explícita: no se certifican.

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
      refresh-after-ms: ${LLM_PROVIDER_CAPABILITY_REFRESH_REFRESH_AFTER_MS:86400000}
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

- **Proveedores que no publican ventana:** ver la tabla y la decisión de arriba.
- **Backoff en memoria por instancia:** con varias réplicas, cada una vuelve a consultar el catálogo
  de los deployments `skipped`, y un reinicio borra el backoff. Con lote 5 cada 5 min no es grave,
  pero no hay estado compartido.
- **Tokenizer aproximado en la ventana certificada:** los modelos sin encoder identificado
  conservan `utf8-codepoint/4`; GPT-OSS cuenta contenido O200K ordinario, sin certificar Harmony.
  La ventana es la publicada por el catálogo, independiente de la exactitud del conteo local.
  Con prompts cerca del límite la admisión puede dar OK y el proveedor rechazar; hoy el presupuesto
  institucional de contexto es el amortiguador, no hay margen propio del tokenizer de respaldo.
- **`signature` no es seguridad:** ver el apartado de diseño.
- **Sin cambios de esquema, contratos OpenAPI ni DTOs**; los dos `code` de `409` quedaron
  documentados como cambio aditivo del contrato 4.8.0.


Nota de compatibilidad: GPT-OSS devuelve exact_tokenizer=false. El estimador local
usa O200K_BASE ordinario para evitar tanto el subconteo /4 como el exceso por bytes;
no cambia el límite configurado, no implementa Harmony ni acredita el framing remoto para ENFORCE. Los demás
modelos sin tokenizer exacto conservan su fallback previo. No hay un margen extra en
SkillContextBudgetService que permita certificar el heurístico anterior.

Para compatibilidad de IDs históricos, checksums y ventana de recertificación autorizada, ver
[procedimiento e impacto](../../06-operacion-calidad-y-pruebas/preparacion-precios-enforce/tokenizacion-y-politica.md#snapshots-y-recertificación-controlada).
No se reescriben snapshots al leer o estimar. El refresh periódico existente sí puede producir
un snapshot nuevo después del redeploy; no se debe confundir con una migración automática añadida por esta PR.
