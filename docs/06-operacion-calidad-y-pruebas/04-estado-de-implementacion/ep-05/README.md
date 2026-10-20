# EP-05 · Tutor seguro y guardarraíles — estado

> **Primera vez que EP-05 tiene código en `llm-service`** (2026-09-12). No existe todavía
> `docs/historias/ep-05/` — esta ficha de estado no reemplaza esa historia pendiente; documenta
> lo que ya se construyó contra el contrato ya acordado
> ([`docs/contracts/llm-service.openapi.yaml`](../../../contracts/llm-service.openapi.yaml) +
> [propuesta de streaming SSE](../../../contracts/llm-service-tutor-interactions-stream-propuesta.md),
> todavía no fusionada), portado de
> [`codigo-ejemplo/ms-evaluacion-llm`](../codigo-ejemplo/ms-evaluacion-llm.md) (carpeta ya
> eliminada).

> **Documento vigente del tutor:** [`tutor-como-funciona.md`](tutor-como-funciona.md) (flujo de
> cada pedido, estado de las 6 capas de seguridad, responsabilidades de Tema 05 y pendientes,
> verificado contra el código al 2026-09-27). Los archivos de abajo tienen el detalle por endpoint.

## Índice

| Endpoint | Código | Estado | Nota |
|---|---|---|---|
| [cómo funciona el tutor](tutor-como-funciona.md) | — | 🟢 | Vista única y vigente del tutor y sus guardarraíles |
| [interactions](interactions.md) | `TutorInteractionController`, `TutorInteractionService` | 🟡 | Camino síncrono completo con guardarraíles e histórico; streaming/SSE fuera de esta pasada |
| [conversations](conversations.md) | `ConversationController`, `ConversationService` | 🟢 | CRUD + histórico multi-turno — revisita una decisión previa, ver el archivo |
| [medición con modelo real](medicion-modelo-real.md) | — | 🟢 | Latencia y calidad con Groq (#4403): recomienda `gpt-oss-120b`; precio corregido (#4400) y `429` del plan gratis |
| [clasificador de intención](clasificador-de-intencion.md) | — | 🟢 | Definición de la capa 4 (#4396): categorías, pedido al modelo y medición con Groq. Integrada en #4397: ver «Capa 4» en [cómo funciona el tutor](tutor-como-funciona.md) |
| [adaptación multilingüe y RAG cross-lingual](adaptacion-multilingue-y-rag-cross-lingual.md) | `TutorInteractionController`, `TutorPrompts`, `TutorPromptTemplate`, `InputGuard` | 🟢 | Soporte `Accept-Language` (`es`/`en`), mimetismo lingüístico, síntesis cross-lingual con `multilingual-e5-base` y guardarraíles localizados/bilingües (`LLM-EP05-H05`) |
| [pasaje a modelo real](pasaje-a-modelo-real.md) | — | 🟡 | Paso a paso para pasar el tutor del bot al modelo real y volver atrás (#4399, #4402). Probado en local; falta ejecutarlo en el servidor |

## Pendiente (no se hizo en esta pasada, dejarlo dicho en vez de inventarlo)

- **Integración con Tema 05 (2026-09-28)**: lo que queda abierto después de conectar el tutor y el
  evaluador por el Gateway y el broker compartido está en
  [`pendientes-integracion-tema05.md`](pendientes-integracion-tema05.md).
- ~~**Historia de usuario formal** para EP-05~~ — ya existe en
  [`historias/ep-05/`](../../../07-planificacion-y-trabajo-equipo/09-epicas-historias-tareas-sprints/historias/ep-05/README.md)
  (H01 a H05).
- **Cuota por alumno en el tutor** — la cuota diaria de 60 consultas (`QuotaRegistry`, configurable vía `llm.tutor.daily-quota`) y el tope de 15 mensajes por desafío ya están implementados en `TutorInteractionService`. Siguen pendientes el límite de tokens por alumno y el techo configurable desde el back office (EP-07 / Tema 12).
- **Streaming SSE** (`POST /tutor/interactions/stream`, Buffer Interceptor PAR-11) — la adenda
  dice explícitamente que hasta que se fusione, el contrato ejecutable es solo el síncrono.
- ~~**Adaptador real a un proveedor**~~ — ya hay proveedores reales en los módulos `provider-*`
  (OpenAI-compatible, que incluye Groq; Anthropic; Gemini). La demo con Groq está en
  [`demo-h01.md`](demo-h01.md).
- **Moderador** (`EP-08`) — el contrato de referencia se preservó en
  [`docs/contracts/llm-service-v1-moderacion-borrador.yaml`](../../../contracts/llm-service-v1-moderacion.openapi.yaml)
  pero no tiene código.
