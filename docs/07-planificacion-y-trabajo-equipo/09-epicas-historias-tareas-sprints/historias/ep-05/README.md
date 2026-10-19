# Historias de usuario — EP-05 · Tutor seguro y guardarraíles

> Fichas en el formato del [template oficial de Historia de Usuario de la Wiki de
> Taiga](../../../10-plantillas/historia-de-usuario-taiga.md). **Carpeta nueva.** El código de EP-05
> se construyó el 2026-09-12/13 sin ficha de HU — ver
> [`docs/estado-implementacion/ep-05/README.md`](../../../../06-operacion-calidad-y-pruebas/04-estado-de-implementacion/ep-05/README.md),
> que ya marcaba explícito: *"Historia de usuario formal para EP-05 — este código se adelantó sin
> ficha."* Estas dos fichas cierran ese hueco.
>
> **Fuente de verdad.** Épica: [`../../epicas/ep-05.md`](../../epicas/ep-05.md). Contrato:
> [`docs/contracts/llm-service-v1.openapi.yaml`](../../../../contracts/llm-service.openapi.yaml) +
> [adenda SSE](../../../../contracts/llm-service-tutor-interactions-stream-propuesta.md). DoR/DoD:
> [23 · §9.2](../../../03-plan-de-construccion-del-producto.md).

## Índice

| ID | Título | Tipo | Pareja | Dep. | Estado |
|---|---|---|---|---|---|
| [LLM-EP05-H01](h01.md) | Recibir una respuesta socrática del tutor, filtrada por los dos guardarraíles *(ex-S05-H01)* | **HU** de valor | P3+P2 | `LLM-EP02-H01` | 🟢 Construida — camino síncrono completo; streaming fuera de alcance (documentado, no es hueco) |
| [LLM-EP05-H02](h02.md) | Retomar una conversación anterior con el tutor *(ex-S05-H02)* | **HU** de valor | P3+P2 | `LLM-EP05-H01` | 🟢 Construida — repositorios sin cobertura de integración real todavía (bloqueo de Docker/Testcontainers) |
| [LLM-EP05-H03](h03.md) | Retomar el hilo de una consulta con el tutor sin perder el contexto *(ex-S05-H03)* | **HU** de valor | P3 | `LLM-EP05-H01`, `LLM-EP05-H02` | 🟢 Construida — auditoría y retención en PostgreSQL completa |
| [LLM-EP05-H04](h04.md) | Aviso claro al alumno cuando supera su cuota de consultas al tutor | **HU** de valor | P3+P2 | `LLM-EP05-H01`, `EP-07·H02`/`H03` | 🟢 Construida — cuota diaria y tope de 15 mensajes por desafío con `429 Retry-After` |
| [LLM-EP05-H05](h05.md) | Adaptación multilingüe del tutor, mimetismo lingüístico y síntesis cross-lingual con RAG | **HU** de valor | P3+P2 | `LLM-EP05-H01`, `LLM-EP05-H03`, `LLM-EP09-H04` | 🟢 Construida — `Accept-Language`, mimetismo `es`/`en` y síntesis cross-lingual verificados E2E |

> **H04 y H05 cierran los compromisos de cuota y soporte multilingüe de EP-05.** H04 implementa el
> KPI de cuota por alumno con `TutorQuotaPolicy` y `QuotaRegistry`; H05 incorpora el soporte
> multilingüe de plataforma (`Accept-Language`), mimetismo lingüístico y síntesis cross-lingual con
> RAG (PR #193).
>
> Las fichas H01–H05 documentan código construido y verificado contra el contrato OpenAPI
> ejecutable.
