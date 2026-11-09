# Agente — El alumno elige en qué fuentes se basa el chat 1 a 1

Fecha: 2026-11-08. Rama `feature/agente-chat-seleccion-materiales` (base `origin/develop` 944a6d6d3).
Contratos: OpenAPI 4.61.0 (aditivo): `GET /courses/{courseId}/agent/chat/materials`, `document_ids` en
`POST /courses/{courseId}/agent/chat/messages` y el código `LLM_AGENT_CHAT_NO_SOURCES` (422). AsyncAPI sin cambios.
Sin migraciones: la elección no se guarda, el front la manda en cada pregunta (acordado con el dueño del pedido).

---

## Decisión anterior

- El chat 1 a 1 ([2026-11-05](2026-11-05-agente-chat-alumno.md)) buscaba siempre en todo el material que el
  alumno tiene disponible para ver. El alumno no podía acotar en qué documentos se basaba la respuesta.

---

## Motivo

- Que el alumno trabaje como en un cuaderno (estilo NotebookLM): elige las fuentes y el agente responde con
  ellas.
- Si no elige ninguna, el agente no arranca y se le pide que elija una.
- Una pregunta relacionada con el curso que las fuentes elegidas no cubren se responde como antes: con lo que
  sabe el modelo y el aviso de que no sale del material.

---

## Regla vigente

1. **Fuentes que puede elegir** (`AgentChatSources`, `GET .../agent/chat/materials`).
   - Los documentos activos con nombre del material disponible del alumno (`StudentMaterialScope`): el mismo
     alcance en el que busca el chat. Un documento sin nombre (hoy no existe: `file_name` es obligatorio en
     `rag_documents`) no se lista ni se puede elegir; sin `document_ids` el chat lo sigue usando.
   - Ordenados por unidad, en el orden del curso, y por nombre; los que no tienen unidad van al final.
   - Mismo corte que la pregunta: 409 `LLM_AGENT_CHAT_UNAVAILABLE` si el agente no responde en el curso.
2. **Pregunta con fuentes elegidas** (`document_ids`).
   - La búsqueda (lo que respalda y lo cercano) se hace solo en las elegidas que siguen disponibles.
   - El modelo recibe los nombres de las elegidas en `<fuentes_elegidas>` (como datos, hasta 20 nombres y el
     resto contado), para saber de qué material habla si el alumno le pregunta.
   - Sin `document_ids`, todo el material disponible, como antes: el widget actual sigue andando. Para
     "todas" el cliente omite el campo, no las lista: el tope de `document_ids` (1000) solo acota el pedido.
3. **Sin fuentes.**
   - `document_ids: []`, o ninguna de las elegidas sigue disponible (se retiró, se cerró su sección o
     Cursos no respondió): 422 `LLM_AGENT_CHAT_NO_SOURCES`.
   - Se corta después del cupo (sin consumirlo) y antes del RAG y del modelo: no gasta la pregunta del día
     ni créditos. Por eso la selección se resuelve antes del budget gate y fuera del `AiCallScope` (dos
     consultas sin modelo): su costo no entra en el plazo ni en la atribución de la llamada de IA.
4. **Lo que no cambia con la elección.**
   - El historial y los mensajes previos que lee el modelo se filtran con todo el material disponible:
     cambiar de fuentes no esconde lo que ya se habló.
   - Las unidades del alumno y el aviso de `course_topic` siguen igual.
5. **Idempotencia.**
   - La clave identifica el turno, no las fuentes: un reintento con la misma clave devuelve el turno guardado
     aunque cambien, y la huella del budget gate sigue el mismo criterio (no suma las fuentes), así un
     reintento en vuelo con otras fuentes tampoco es otra operación. El front manda otra clave si cambian.

---

## Límites conocidos

- La elección vive en el front; otro dispositivo arranca con su propia elección.
- Si Cursos no responde, el alumno no tiene fuentes para elegir y una pregunta con `document_ids` da 422.
- Las menciones al @agente en el canal y los foros no cambian: responden en público y buscan en el material
  abierto para todo el curso.

---

## Evidencia

- `AgentChatServiceTest`, `AgentChatControllerTest`, `AgentPromptBuilderTest`, `LlmErrorCodeContractTest`.
- `AgentChatHttpIT` (Postgres real): pone en cero el presupuesto compartido del gateway al empezar cada test,
  como `AgentDailyQuotaIT`, para no depender del orden de las demás IT del fork.

---

## Revisión del PR #448

- Tope de `document_ids` 200 → 1000 y contrato explícito: "todas" se pide omitiendo el campo.
- `GET .../materials` responde 409 cuando el agente no responde en el curso, como la pregunta.
- La huella del budget gate ya no suma las fuentes (coherente con el replay por clave); las sobrecargas de
  compatibilidad de `ask` y `fingerprint` se quitaron.
- El prompt del chat quedó en una sola concatenación legible.
