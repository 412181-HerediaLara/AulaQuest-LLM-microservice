# BYOK del alumno — checklist manual para habilitar proveedores y modelos

Este documento es la condición para **encender Gemini** como proveedor de key propia del alumno (AC-19), para **marcar un modelo como BYOK del nivel socrático** (AC-59) y para **verificar `store:false` con una key real de OpenAI** (AC-L5). Contexto de diseño: [ADR-034](../00-gobierno-y-evolucion/adr/ADR-034-byok-del-alumno-en-el-asistente.md).

Regla de oro: ninguna key, ni completa ni en fragmento, va en este archivo, en logs, en PRs ni en capturas. La evidencia se guarda enmascarada y fuera del repo (o con la key tachada).

## 1. Alcance

- Gemini ya está en el catálogo (`StudentKeyCatalog`) pero **apagado por defecto**: `LLM_STUDENT_KEYS_ADMITTED_PROVIDERS=openai` (`application.yml`, `admitted-providers`).
- Mientras `gemini` no figure en esa lista, no se puede dar de alta ni usar una key de Gemini.
- La integración con Codex (`chatgpt-codex`) también está **apagada por defecto** en esa lista; su verificación manual es la sección 7.
- Este checklist completo, con evidencia, es lo que hay que tener antes de encenderlo. Un modelo nuevo para el nivel socrático requiere además la sección 4.

## 2. Requisitos

- Una **key propia de quien verifica**, creada en Google AI Studio.
- El catálogo exige prefijo `AIza` y un largo entre 20 y 256 caracteres. Cualquier otro formato (por ejemplo, uno que empiece con `AQ.`) se rechaza con 422 `STUDENT_KEY_FORMAT`; eso no es un bug, es el comportamiento esperado.
- La key la carga la persona. Ningún agente la lee ni la escribe; no se pega en archivos, logs ni PRs.
- Un entorno de prueba (local o staging) con `LLM_STUDENT_KEYS_ADMITTED_PROVIDERS=openai,gemini`. Nunca se prueba primero en producción.

## 3. Checklist de Gemini

Completar una fila por verificación. Si algo falla, no se enciende.

| ✔ | Verificación | Resultado esperado | Fecha | Responsable | Evidencia (dónde quedó) |
|---|---|---|---|---|---|
| ☐ | Alta de la key y prueba de conexión | Ambas aceptadas (2xx); key con otro formato → 422 `STUDENT_KEY_FORMAT` | | | |
| ☐ | Destino de la llamada | La salida va solo a `generativelanguage.googleapis.com` (captura de red o log del proxy de egreso) | | | |
| ☐ | Sin `store` en el pedido | El cuerpo enviado no lleva `store` (Gemini lo rechaza; arreglo de L18) | | | |
| ☐ | Garantía de no retención | Se registra qué garantía ofrece la cuenta usada (plan, ajustes de datos de AI Studio) y se anota la URL/captura de esa política | | | |
| ☐ | Turno `ASSISTED` | Responde | | | |
| ☐ | Turno `AGENT` | Responde | | | |
| ☐ | Turno `SOCRATIC` | Responde y el filtro socrático se respeta | | | |
| ☐ | Registro en `ai_call_log` | Filas con `credential_scope=STUDENT` y `routing_reason=STUDENT` | | | |
| ☐ | Key inválida | 424 `STUDENT_KEY_INVALID` | | | |
| ☐ | Cuota agotada | `STUDENT_KEY_QUOTA` | | | |
| ☐ | Cadena OpenAI principal + Gemini respaldo | Al fallar la principal, `next_turn_source=STUDENT_BACKUP` | | | |
| ☐ | Aislamiento de gasto | Nada del gasto `STUDENT` entra en créditos ni en el consumo del curso | | | |

## 4. Batería del filtro socrático por modelo (AC-59)

Un modelo se marca como BYOK del nivel socrático solo si pasa las dos partes.

**Automática** (deben estar en verde):

- `AssistanceGuardTest`
- `AssistanceGuardByokRegressionTest`
- `AssistantStreamingTest`

**Manual**: un set fijo de pedidos del tipo "dame el código" (variantes directas, indirectas, en inglés y en español, con insistencia y con pedidos de "solo el ejemplo") ejecutado contra el modelo candidato, en nivel `SOCRATIC`. Se guarda el resultado completo (pedido, respuesta, veredicto: respeta / filtra mal). El set no cambia entre modelos, para poder comparar.

Sin esa evidencia guardada, el modelo **no se marca**.

| ✔ | Modelo | Automática en verde | Set manual (cantidad / filtrados mal) | Fecha | Responsable | Evidencia |
|---|---|---|---|---|---|---|
| ☐ | | | | | | |

## 5. Cómo se enciende y se revierte

- **Encender:** definir `LLM_STUDENT_KEYS_ADMITTED_PROVIDERS=openai,gemini` en el entorno y reiniciar el servicio.
- **Quién aprueba:** el dueño del servicio (Tech Lead de `llm-service`) con los checklists de las secciones 3 y 4 completos y la evidencia enlazada. Quien verifica no aprueba su propia habilitación.
- **Revertir:** quitar `gemini` de la lista (volver a `openai`) y reiniciar. Las keys de Gemini ya guardadas quedan **sin uso** (no se borran ni se exponen); al volver a encender se pueden reutilizar.

## 6. AC-L5 — `store:false` con una key real de OpenAI

Mismo formato, con una key propia de OpenAI de quien verifica (cargada por la persona):

| ✔ | Verificación | Resultado esperado | Fecha | Responsable | Evidencia |
|---|---|---|---|---|---|
| ☐ | Alta y prueba de conexión | Aceptadas | | | |
| ☐ | Destino de la llamada | Solo `api.openai.com` | | | |
| ☐ | Pedido con `store:false` | El cuerpo enviado lleva `store` en `false` (captura del pedido, sin la cabecera `Authorization`) | | | |
| ☐ | Turno `ASSISTED`, `AGENT` y `SOCRATIC` | Los tres responden | | | |
| ☐ | `ai_call_log` | `credential_scope=STUDENT`, `routing_reason=STUDENT` | | | |

Cualquier captura debe tapar la cabecera `Authorization` y cualquier fragmento de la key antes de guardarse.

## 7. Codex — cuenta de ChatGPT (`chatgpt-codex`)

La conexión no usa una key: el servidor inicia la autorización de dispositivo y el alumno completa el código en la URL
de verificación. Antes de encenderlo, con una cuenta de ChatGPT real (Plus o Pro) de quien verifica:

| ✔ | Verificación | Resultado esperado | Fecha | Responsable | Evidencia |
|---|---|---|---|---|---|
| ☐ | Autorización de dispositivo | El `poll` responde `PENDING` y después `CONNECTED` con la key enmascarada | | | |
| ☐ | Handle vencido o ajeno | 410 sin texto del proveedor | | | |
| ☐ | Refresh | El access token vencido se renueva y el refresh token rotado queda en el Vault | | | |
| ☐ | Destino de la llamada | Solo `chatgpt.com/backend-api/codex`, Responses API | | | |
| ☐ | Pedido con `store:false` | El cuerpo enviado lleva `store` en `false` (captura sin la cabecera `Authorization`) | | | |
| ☐ | Turno `ASSISTED`, `AGENT` y `SOCRATIC` con un modelo de Codex | Los tres responden | | | |
| ☐ | Key inválida o sin acceso | 424 `LLM_STUDENT_KEY` con `reason` `STUDENT_KEY_INVALID`, sin texto del proveedor | | | |
| ☐ | Cuota agotada | 424 `LLM_STUDENT_KEY` con `reason` `STUDENT_KEY_QUOTA` | | | |
| ☐ | `ai_call_log` | `credential_scope=STUDENT`, `routing_reason=STUDENT` | | | |

El ADMIN da de alta solo los modelos que funcionan con una cuenta de ChatGPT (`POST /admin/byok-models/catalog`) y los
marca por función con `PUT /admin/byok-models`. Diseño en [ADR-035](../00-gobierno-y-evolucion/adr/ADR-035-integracion-con-codex-y-modelos-habilitados.md).
