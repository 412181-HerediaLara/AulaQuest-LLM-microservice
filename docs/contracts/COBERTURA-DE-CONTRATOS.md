# Cobertura de contratos — `llm-service`

**Generado:** 2026-09-23 a partir del output real de `OpenApiContractTest.reportsBuiltRoutesTheContractDoesNotDocumentYet`.  
**Propósito:** declarar formalmente qué cubre cada contrato OpenAPI publicado, qué rutas son internas por diseño, y cuáles quedan pendientes de documentar en futuros sprints. Cierra el pendiente de H05·CA3/CA5 sobre «rutas construidas sin acuerdo escrito».

---

## Contratos publicados

| Contrato | Versión | Consumidor principal | Rutas que cubre |
|---|---|---|---|
| [`llm-service.openapi.yaml`](llm-service.openapi.yaml) | 2.0.0 (OpenAPI 3.1.0) | `admin-service`, equipos de integración | Golden set, calibración, rúbrica, proveedores, shadow, credenciales |
| [`llm-service-v1-moderacion.openapi.yaml`](llm-service-v1-moderacion.openapi.yaml) | 4.0.1 (OpenAPI 3.0.3) | chat (cliente registrado `notifications-service`, scope `llm.moderation.decide`) | Solo `POST /moderation/v1/decisions` (veredicto + severidad). Apelación, incidentes y retención son de chat desde INT-06: el código se borró, no queda plan B |
| [`llm-service.asyncapi.yaml`](llm-service.asyncapi.yaml) | AsyncAPI 3.0.0 | `practice-service`, `notifications-service` | Eventos Kafka (productor/consumidor) |

---

## Clasificación de las 41 rutas sin documentar en el contrato principal

Resultado del 2026-09-23: `OpenApiContractTest` reportó 41 rutas en código que `llm-service.openapi.yaml` no documenta. Su clasificación formal es la siguiente:

### Grupo A — Cubiertas por `llm-service-v1-moderacion.openapi.yaml` (2 rutas)

> **Actualizado el 2026-10-02 (EP-08)** con la salida de `OpenApiContractTest` de ese día. Los grupos B y C
> siguen siendo la foto del 2026-09-23.

> ⚠️ **Cambió el 2026-10-07 (INT-06).** Apelaciones, incidentes, retención y la ruta `DELETE` de retiro se
> **borraron** del código: ya no son plan B y `llm.moderation.human-loop.enabled` no existe. El contrato de
> moderación (OpenAPI 4.0.1) tiene una sola ruta, `POST /api/llm/moderation/v1/decisions`. Las rutas de
> administración (`/api/llm/admin/moderation/corpus/**`, `golden/**` y `policy/**`, MOD-H09 a MOD-H10b) están
> en el contrato principal [`llm-service.openapi.yaml`](llm-service.openapi.yaml). El párrafo y el bloque de
> abajo quedan como antecedente del 2026-10-02.

Desde `H01-06` la moderación responde solo bajo `/api/llm` (se quitaron las variantes sin prefijo). Desde
`TEC-01` apelaciones, incidentes y política de retención pasaron a chat: siguen en el código como plan B pero
solo se registran con `llm.moderation.human-loop.enabled=true`, y el test (que respeta ese flag) ya no las
cuenta. La vista HTML `/moderation/ui/incidents` se borró. Las dos rutas que quedan están en el contrato 1.2.0:

```
DELETE /api/llm/moderation/v1/decisions/{}
POST   /api/llm/moderation/v1/decisions
```

### Grupo B — Pendientes de contrato (EP-09 RAG y Tutor, sprint futuro) (11 rutas)

Estas rutas están construidas en el código pero su contrato con los equipos consumidores (`chat-service`, frontend) está pendiente de redacción y acuerdo formal. Se documentarán en el sprint que cierre EP-09.

> **2026-10-03 (HU #3953, #3957):** `POST /api/llm/rag/chat` y `GET`/`PUT /api/llm/admin/rag/support-policy` pasaron al contrato (OpenAPI 2.1.0), con los estados de abstención `ABSTAINED_INSUFFICIENT_SUPPORT` y `ABSTAINED_INVALID_CITATION`.

```
DELETE /api/llm/rag/documents/{}
GET    /api/llm/rag/documents
GET    /api/llm/rag/documents/{}/chunks
GET    /api/llm/rag/documents/{}/images
GET    /api/llm/tutor/conversations
GET    /api/llm/tutor/conversations/{}/messages
POST   /api/llm/rag/documents
POST   /api/llm/rag/documents/sample
POST   /api/llm/rag/documents/{}/diagrams
POST   /api/llm/rag/documents/{}/images/{}/decode
POST   /api/llm/tutor/conversations
POST   /api/llm/v1/agent/mentions
```

> 2026-10-22: `POST /v1/agent/mentions` mantiene el pedido, suma `document_id` y `chunk_index` en las
> citas y queda por compatibilidad: las menciones llegan por eventos
> (`CHAT_AGENT_MENTIONED`, `COMMUNITY_AGENT_MENTIONED`, AsyncAPI 9.11.1). Sigue sin contrato porque el
> control del llamador está en modo observación (`LLM_AGENT_ENFORCE_GATEWAY_IDENTITY=false`): documentarlo
> como `gatewayService` prometería una protección que no se aplica.
>
> 2026-10-29: la respuesta de `POST /v1/agent/mentions` suma `page_type` y `similarity` en cada cita
> (SDD 09). Son campos aditivos y opcionales, y `similarity` es la similitud vectorial cruda, sin el
> ajuste del re-ranking. El evento `AGENT_MENTION_RESOLVED` los declara en AsyncAPI 9.19.0; los
> consumidores deben tolerarlos o ignorarlos. La ruta HTTP sigue fuera del contrato OpenAPI v1.
>
> Las rutas `GET`/`PUT /api/llm/courses/{courseId}/agent` (OpenAPI 4.13.0) están documentadas en el
> contrato principal; no forman parte de esta clasificación de rutas sin documentar.

### Grupo C — Internas / diagnóstico, sin contrato público por diseño (8 rutas)

Estas rutas son de diagnóstico o infraestructura interna. No se exponen en el contrato público por decisión de diseño (ADR-015: solo el API Gateway publica puertos; estas rutas no están en la ruta del Gateway).

```
GET  ${}/ping               ← healthcheck interno del gateway-mock
GET  /api/llm/admin/gateway/calls
GET  /api/llm/admin/gateway/usage
GET  /api/llm/internal      ← endpoint de diagnóstico interno
GET  /api/llm/jwks-status   ← diagnóstico del estado de JWKS
GET  /api/llm/whoami        ← diagnóstico de identidad delegada
```

---

## Adenda S1 con `admin-service`

**Estado al 2026-09-23:** pendiente de confirmación escrita por parte de `admin-service`.

La adenda propuesta cubre las operaciones del Grupo A (golden set, calibración, rúbrica) ya incluidas en `llm-service.openapi.yaml` v2.0.0. La integración fue verificada contra el mock (`npx @stoplight/prism-cli mock`) por `admin-service` el 2026-09-13 (registrado en `PREGUNTAS-ABIERTAS.md`); falta el acuse de recibo formal en el repositorio.

**Acción pendiente:** solicitar al equipo de `admin-service` que registre su aprobación en este documento o en el PR correspondiente antes del cierre de sprint.

---

## `UNDOCUMENTED_ROUTE_COUNT_CEILING`

El test `OpenApiContractTest.reportsBuiltRoutesTheContractDoesNotDocumentYet` fija el techo en **41**. Ese número solo puede bajar:

- Cuando se publique el contrato de EP-09 (RAG/Tutor), el Grupo B pasará al contrato principal → el techo baja ~13.
- Si se crea un contrato específico de rutas de admin/diagnóstico, el Grupo C también saldrá del techo → baja ~8 más.
- Las rutas del Grupo A ya tienen contrato (moderación); podrían excluirse del scanner del test en una iteración futura si se agrega un segundo contrato al `OpenApiContractTest`.
