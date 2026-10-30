# 2026-10-30 — El @agente charla como un ayudante de cátedra

- **Decisión anterior:** el agente respondía solo con el material, con un prompt estricto ("respondé
  solo con lo que dice el material") y una abstención fija sin modelo cuando el material no
  respaldaba la mención. En la práctica contestaba como un buscador ("El material provisto no
  contiene información…"), aunque la pregunta fuera de la materia o un saludo.
- **Motivo:** pedido del equipo (2026-10-30): que sea chateable y más humano, que salude y pregunte
  de qué tema se quiere hablar, que responda con su conocimiento las dudas de la materia que el
  material no cubre (avisando que no salen del material) y que la respuesta tenga un tope de largo
  controlado antes de publicarla.
- **Regla vigente** (`llm.agent.conversational.enabled`, `true` por defecto):
  - Un solo prompt (`AgentPromptBuilder.CONVERSATIONAL_SYSTEM_PROMPT`) con o sin respaldo. El
    modelo empieza con una etiqueta que lee `AgentReply`: `[MATERIAL]` (lleva las citas del
    material), `[TEMA_DEL_CURSO]` (sin citas y con el aviso, que agrega siempre el código),
    `[CHARLA]` (devuelve el saludo y pregunta de qué tema hablar) y `[FUERA_DEL_CURSO]` (rechazo
    amable sin responder lo pedido).
  - Un `[MATERIAL]` sin respaldo del RAG se publica como tema del curso, con el aviso: el modelo no
    puede presentar como del material algo que el material no respalda.
  - Los guardarraíles no cambian: jailbreak y guardarraíl RAG antes del modelo, sin resolver
    evaluaciones ni desafíos, sin programas completos, sin arrobas, material y conversación como
    datos, moderación previa de toda respuesta y cuota del agente.
  - Largo: se pide un máximo de 450 caracteres. Antes de moderar, si la respuesta supera
    `ANSWER_MAX_CHARS` (600, con el aviso incluido) se le pide al modelo que la condense; si el
    resultado viene vacío o igual se pasa, se corta en el último fin de oración.
  - Sin respaldo, el prompt recibe los tres fragmentos más parecidos, aunque no lleguen al umbral,
    para saber de qué trata el curso. `RagQueryService` devuelve ahora también lo que quedó por
    debajo del umbral (`Ranked`); el tutor sigue recibiendo solo lo seleccionado.
  - En `false` vuelven el prompt estricto y la abstención sin modelo.
- **Contratos:** sin cambios. El texto sigue en `reply_text`; las citas viajan igual, vacías cuando
  la respuesta no sale del material.
- **Migraciones:** ninguna.
- **Evidencia:** `AgentReplyTest`, `AgentMentionConversationalTest` (saludo, rechazo, tema del curso
  con y sin respaldo, citas solo del material, condensación y corte), `TutorRagContextServiceTest`
  (fragmentos por debajo del umbral) y el `verify` completo del PR.
