# Cuaderno del alumno: capas de seguridad y perfil del profesor

Fecha: 2026-11-17. Aditivo. Migraciones V279 (perfiles del profesor) y V280 (resúmenes). OpenAPI 4.97.0 y 4.98.0.
Diseño por fases en [`19-sdd-cuaderno-profesor-y-estudio.md`](../03-capacidades-de-ia/rag-e-ingesta/19-sdd-cuaderno-profesor-y-estudio.md)
(F8 a F11).

## Qué cambia
- **Seguridad del cuaderno (F8).** `POST .../agent/notebook/messages` aplica la capa de entrada completa del tutor
  (`InputGuard.isSuspicious`: suma delimitadores de rol falsos y contenido codificado legible) y, por primera vez, un
  guardarraíl de salida (`NotebookReplyGuard`): una respuesta que repite las instrucciones del sistema se reemplaza
  por un texto fijo, y si sus bloques de código suman más de 12 líneas se ocultan y queda la explicación. Al indexar
  una fuente propia se cuentan los fragmentos con instrucciones para el modelo, sin bloquearla. Todo se mide en
  `llm.agent.notebook.guardrails` (`layer`, `reason`). Además usa la capa 4 del tutor socrático: el mismo
  clasificador de intención corta la manipulación y la agresión, y lo ajeno a la materia si las fuentes no traen nada,
  sin llamar al modelo principal ni gastar la pregunta. La burbuja del agente no cambia.
- **Resúmenes con el alfiler (F10).** El alumno pide en el chat un resumen de un tema y el agente responde con un
  título y el resumen en Markdown, con citas y hasta 4.000 caracteres (`kind: summary`). Puede pedirle cambios en el
  mensaje siguiente y guardar la versión que le sirve con el alfiler: `POST .../messages/{messageId}/save-as-note`
  la suma como nota propia con sus fuentes al final, marcada como `generated`.
- **Preguntas de práctica (F11).** El alumno le pide al cuaderno que le tome preguntas y todo pasa en el chat, como en
  NotebookLM: el agente pregunta, el alumno responde y el agente corrige con pistas, sin notas. Es una instrucción del
  prompt: sin migración ni cambio de contrato, y sin relación con los teóricos del curso.
- **Perfil del profesor (F9).** El alumno elige cómo le explica el agente del cuaderno: opciones de un catálogo
  (`tone`, `teaching_style`, `depth`, `answer_length`), un nombre y hasta 300 caracteres de indicaciones. Rutas
  `GET`/`PUT`/`DELETE` en `/courses/{courseId}/agent/notebook/profile` (predeterminado del alumno en el curso) y en
  `/conversations/{conversationId}/profile` (el de una conversación, que hereda el predeterminado mientras no tenga
  uno). `save_as_default` fija el de una conversación como predeterminado.

## Decisiones
- El perfil **no cambia las reglas** del agente: las instrucciones del cuaderno quedan intactas y adelante; las
  opciones del catálogo suman frases fijas escritas en el código y el texto del alumno viaja como dato en
  `<preferencias_del_alumno>`. Con el perfil del sistema el prompt es idéntico al anterior.
- El nombre y las indicaciones se revisan al guardar (delimitadores falsos, contenido codificado, frases de evasión
  y pedidos de solución). El rechazo responde 400 `LLM_AGENT_GUARDRAIL_BLOCKED` con un mensaje general que no repite
  el texto. No se aplica el filtro de groserías del chat: busca por subcadena y rechazaría «ágil».
- El guardarraíl de salida no reutiliza `AssistanceGuard`: ese filtro oculta cualquier línea con forma de código y en
  el cuaderno un fragmento corto es legítimo. Se usa un tope por líneas de código (`CodeLengthGuard`).
- Los perfiles se borran con su conversación (cascada) y con la cohorte al archivarse.

## Pendiente
- Pantalla del perfil en `2026-PIV-TPI-FE`.
- Probar con un modelo real que cada opción del catálogo cambia el estilo como se espera: las pruebas comprueban la
  estructura del prompt, no la obediencia del modelo.
