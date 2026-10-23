# Proveedores LLM — la key de OpenAI oficial queda solo para la moderación del chat

Fecha: 2026-10-22. Proveedores LLM y moderación social del chat.
Contrato `llm-service.openapi.yaml` 4.10.0 → 4.10.1, solo texto: no cambian los esquemas. Sin migración ni
configuración nueva.

## Decisión anterior

El descubrimiento de una key `openai-compatible` con `baseUrl` en `api.openai.com` era genérico: "Probar
conexión" ofrecía todos los modelos de chat que publica OpenAI más `omni-moderation-latest`, y se podían
registrar modelos de chat y de embeddings. Groq, OpenRouter y Gemini ya tenían una lista fija.

## Motivo

La key de OpenAI se carga para la moderación social del chat (omni-moderation es el respaldo del moderador).
Ofrecer sus modelos de chat y de embeddings llenaba el selector con modelos que la plataforma no usa y
ocupaba el tope de 3 modelos por proveedor. El filtro global `LLM_PROVIDERS_DISCOVERY_ALLOWED_MODELS` no
alcanza: vale para todas las keys y, vacío, ofrece el catálogo entero.

## Regla vigente

- Una key con `baseUrl` en `api.openai.com` (sin distinguir mayúsculas) tiene una lista fija de chat vacía:
  "Probar conexión" ofrece solo `omni-moderation-latest`.
- Registrar un modelo de chat o de embeddings en esa key responde 400 `validation_error` con
  `field: model_id`. Los clasificadores de moderación se siguen registrando.
- Vale para las keys globales, de curso y personales (Mis claves de IA).
- Los modelos que ya estaban registrados siguen funcionando y se pueden asignar.
- Otro host compatible (un proxy, un endpoint institucional o local) conserva el descubrimiento genérico.
- Un host solo de moderación no escribe el aviso "Descubrimiento sin modelos" en el log: no ofrecer chat es lo
  esperado.

## Qué cambia en cada lado

- **`llm-service`:** este cambio.
- **Front:** nada. Muestra lo que devuelve "Probar conexión". Un docente con solo una key de OpenAI ve
  "Tus keys todavía no ofrecen modelos de chat."
- **Server:** si la key de OpenAI ya tiene 3 modelos registrados, "Probar conexión" devuelve solo esos y omni
  no aparece: hay que quitar uno desde Proveedores LLM.

## Archivos

- Catálogo: `OpenAiModelCatalog` (lista vacía para `api.openai.com`, `isModerationOnly`, `hasFixedChatList`).
- Adapter: `OpenAiCompatibleProviderAdapter` (`registersEmbeddings` y el aviso del log).
- SPI: `AiProviderAdapter.registersEmbeddings`, `true` por defecto; `EndpointGuardedProviderAdapter` lo delega.
- Registro: `ProviderCredentialAdminService.registerModel`.
- Contrato: `llm-service.openapi.yaml` 4.10.1.

## Evidencia de prueba

- Tests nuevos y ajustados: `OpenAiModelCatalogTest`, `OpenAiCompatibleProviderAdapterDiscoveryTest`,
  `ProviderCredentialAdminServiceTest`, `ProviderEndpointGuardTest` y
  `DemoProviderAliasesConfigurationTest`, con casos para la key de OpenAI (solo
  omni, sin chat ni embeddings, sin aviso en el log), el rechazo de embeddings en el registro, la delegación
  del adapter con control de endpoints y la de los alias del perfil `local-demo`.
- `./mvnw clean verify` completo en verde sobre `f16f12ed4d18b64fed9b716da45c34e08849440c`: 7606 tests
  unitarios y 1536 de integración de `llm-service` (0 fallas, 0 errores), resto de los módulos sin fallas,
  cobertura de líneas 95.89% en `app` (umbral 90%), Checkstyle y PMD sin violaciones. El commit siguiente
  solo agrega esta evidencia.
