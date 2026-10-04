# Aviso a consumidores — `POST /api/llm/rag/chat` entra al contrato (OpenAPI 2.1.0)

> **Para:** front compartido (Angular) y llm-workbench. **Fecha:** 2026-10-03. **HU:** #3953
> (LLM-EP09-H04, "Abstenerse cuando el material no respalda la respuesta").

**Qué cambia**

1. `POST /api/llm/rag/chat` ahora está en el [contrato](../llm-service.openapi.yaml) (`RagChatRequest` /
   `RagChatResponse`). El cuerpo y los campos son los mismos que ya devolvía el servicio: no hay que
   cambiar el request.
2. Dos valores nuevos de `estado`, ambos con `200`, `fuentes` vacía y sin respuesta del modelo para mostrar:
   - `ABSTAINED_INSUFFICIENT_SUPPORT`: el material elegido no alcanza para responder con respaldo
     (`tokensGastados: 0`).
   - `ABSTAINED_INVALID_CITATION`: el modelo citó una fuente o página que no estaba entre los fragmentos
     recuperados y la respuesta se descartó.
3. `BLOCKED_INJECTION` ahora también aparece si la respuesta del modelo reproducía el prompt de sistema.

**Qué tienen que hacer**

- Mostrar `respuesta` (ya viene redactada para el alumno) y, si quieren, `mensajeValidacion` como detalle.
- **Tratar cualquier `estado` distinto de `OK` que no conozcan como abstención**: es la regla del contrato
  para que futuros estados no rompan la UI.
- No inferir citas del texto de `respuesta`: las fuentes válidas son siempre las de `fuentes`.

**Para ADMIN (backoffice):** `GET`/`PUT /api/llm/admin/rag/support-policy` ajusta umbral de similitud,
top-k, mínimo de fragmentos y la exclusión de fragmentos marcados, sin redeploy (rol ADMIN).

**Rollout:** la política arranca **permisiva** (`minScore: -1`): hasta calibrar el umbral con material
real (#3999) el chat solo se abstiene cuando la búsqueda no trae ningún fragmento, igual que antes. Después
de calibrar, un ADMIN fija el umbral por ese endpoint; no hace falta deploy.

**Mock:** Prism lee el mismo OpenAPI (`docs/contracts/MOCK.md`); ya incluye los ejemplos `conRespaldo` y
`sinRespaldo`.
