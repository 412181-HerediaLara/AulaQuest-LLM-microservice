# ADR-034 — BYOK del alumno en el asistente por niveles

Estado: propuesto con la key propia del alumno para `/assistant/steps` (rama `feat/student-assistant-key`), ampliado
el 2026-11-12 con el BYOK unificado (OpenAPI 4.78.0).
Fecha: 2026-11-12.
Relacionados: ADR-027 (keys en Vault y configuración por curso), ADR-029 (key personal del docente),
ADR-031 (economía por partidas), ADR-033 (asistente por niveles y código del alumno al proveedor).

## Contexto

Un curso puede querer que el alumno pague su propio uso del asistente (tutor socrático, `ASSISTED` y `AGENT`) con su
key de OpenAI o Gemini, en lugar de los créditos de la plataforma. ADR-029 solo admite la key personal del
**docente**, que nunca aplica al asistente. Hace falta un camino para la key del **alumno** sin aflojar ninguna
otra regla del asistente: prompt, herramientas, filtro de salida, clasificador, topes por paso y cuotas diarias
quedan idénticos.

## Decisiones

1. **Activación por datos, sin flag.** La key del alumno se usa solo si el curso tiene una política
   (`course_student_key_policy`) con modo de práctica distinto de `SYSTEM_ONLY` y el alumno cargó una key. No existe
   `LLM_STUDENT_KEYS_ENABLED` ni otro flag: el criterio de aceptación es **«sin política, todo igual que hoy»**, y el
   test que lo cubre se llama y se documenta así. Sin política (y sin fila de modo de función) el comportamiento es el
   de siempre, byte a byte. Borrar la política o volverla `SYSTEM_ONLY` es el interruptor inmediato del curso para el
   turno siguiente.
2. **Solo en práctica.** Únicamente un intento cuyo `attempt_mode` es exactamente `PRACTICE` puede usar la key
   del alumno. `ASSESSMENT` (y cualquier otro valor, vacío o nulo) usa siempre la key del sistema; la política
   no admite otro modo de evaluación. `attempt_mode` es un string abierto en el contrato (OpenAPI 4.78.0 vuelve a
   quitarle el `enum`), con `PRACTICE` y `ASSESSMENT` como valores conocidos. Los tres niveles (`SOCRATIC_TUTOR`,
   `ASSISTED` y `AGENT`) pueden usar la key del alumno, cada uno con el modelo que el curso fijó para su función.
3. **Alcance de credencial `STUDENT`.** La key del alumno es una fila de `provider_credentials` con alcance
   `STUDENT` (secreto en el Vault, `owner_user_id` = alumno, siempre con organización) enlazada desde
   `student_assistant_key`. Para el proveedor OpenAI el servidor fija la URL base (`https://api.openai.com/v1`); el
   alumno no puede elegir un destino. El Gateway solo admite una credencial `STUDENT` si el dueño es el alumno de
   la llamada, el dominio es `ASSISTANT`, el intento es el del turno fijado y el modo es `PRACTICE`, la función es
   `TUTOR` o `CODE_AGENT`, la fila de `student_assistant_key` existe para ese alumno en la organización del contexto y el
   destino es el endpoint fijo del catálogo con host en la lista permitida; si no, no se invoca. La key personal de un
   docente sigue sin aplicar al asistente.
4. **Proveedores: OpenAI y Gemini permitidos, Gemini apagado por defecto.** Anthropic queda fuera: no tiene una forma
   de pedir, por llamada, que no se guarde el intercambio. La lista permitida está en el código; la configuración solo
   puede achicarla y por defecto admite solo `openai` (`llm.student-keys.admitted-providers`). Gemini se habilita después
   de verificarlo a mano con una cuenta real (conexión, key inválida, cuota, timeout y que los errores no expongan secretos).
5. **Credencial fija por turno.** Prácticos envía `turn_id` y el modo `student_key_mode` que congeló al abrir el
   intento. El primer paso de un turno decide la credencial y la registra (`assistant_turn_credential`); los pasos
   siguientes la usan tal cual aunque cambien la política o el estado de la key. Si la key del turno desapareció, el
   paso responde `STUDENT_KEY_REQUIRED` (o `STUDENT_KEY_CHANGED` si se rotó o borró entre dos pasos): nunca se pasa al
   sistema a mitad de un turno. Si la key falla no hay respaldo dentro del turno; el turno siguiente vuelve a decidir
   (`STUDENT_THEN_SYSTEM` cae al sistema, `STUDENT_ONLY` repite el error con la razón de la key).
6. **El curso fija el modelo.** Por cada proveedor la política fija un despliegue del sistema; la llamada del
   alumno usa el `model_id` de ese despliegue (con su perfil y topes) y la credencial del alumno. El ADMIN marca qué
   modelos son aptos para el tutor y para el agente de código (`/admin/byok-models`) y la política solo fija modelos
   marcados para la función. El alumno ordena sus keys: la primera es la **principal** y la segunda el **respaldo**
   (`PUT /me/assistant-key/order`). La cadena se evalúa una vez al empezar el turno: gana la principal usable, después el
   respaldo y por último el sistema (o 424 con `STUDENT_ONLY`); una key sin proveedor admitido, sin modelo fijado y
   habilitado, suspendida, fallida o en espera por cuota se saltea y se informa en `skipped_keys`.
7. **Sin almacenamiento en el proveedor.** Toda llamada con una credencial `STUDENT` lleva la marca
   `forbidProviderStorage`; el adaptador de OpenAI agrega `"store": false` al cuerpo; el de Gemini no manda nada, porque
   `generateContent` no tiene ese campo y responde 400. Con cualquier otra
   credencial el cuerpo no cambia.
8. **Fuera de los créditos de la plataforma.** La llamada no pasa por `IndividualBudgetInvocation`, corre como
   llamada personal (`PersonalKeyCall`: sin topes ni cobro de la plataforma) y `ai_call_log` registra
   `credential_scope = STUDENT`, excluido de los consumos de créditos y de topes del sistema. Las cuotas diarias de
   pasos del asistente no cambian.
9. **Errores sin texto del proveedor.** Un fallo de la key responde 424 `LLM_STUDENT_KEY` con `reason`,
   `next_turn_source` (`STUDENT_PRIMARY`, `STUDENT_BACKUP`, `SYSTEM` o `NONE`) y `skipped_keys`, nunca 429 y nunca con
   texto del proveedor. `INVALID` y `QUOTA` marcan la key `FAILING`; `FAILED` (5xx, timeout, otros) solo anota la falla y
   la key sigue activa; cinco fallas seguidas la suspenden hasta que el alumno la rota o la prueba con éxito.

## Consecuencias

- El código del alumno ya salía al proveedor del curso (ADR-033); con la key propia sale al proveedor del alumno, por
  lo que el alumno acepta una versión del consentimiento antes de guardar la key y Prácticos solo ofrece el modo cuando
  el curso lo habilita.
- La respuesta del asistente suma `provider`, `model`, `credential_scope` (`SYSTEM`, `COURSE`, `STUDENT`),
  `skipped_keys` y los tokens del clasificador; el error 424 suma `reason`, `next_turn_source` y `skipped_keys`; todo
  aditivo (OpenAPI 4.78.0).
- Dos permisos nuevos en el catálogo: `llm.assistant-key.manage` (el alumno gestiona su key) y
  `llm.student-key-policy.manage` (el docente ve y cambia la política y el estado de las keys del curso).
- Agregar otro proveedor exige que permita no guardar el intercambio por llamada y revisar esta decisión.

## Enmienda 2026-11-12 — BYOK unificado

10. **Compuerta de función.** El ADMIN da a cada función (`tutor`, `code_agent`, `moderator`) un modo `ORGANIZATION`,
    `TEACHER_KEY_ONLY` u `OFF` (`/admin/function-modes`). Se evalúa en cada paso, antes de elegir la key y también en
    turnos ya fijados: `OFF` corta con 409 `LLM_FUNCTION_DISABLED`; `TEACHER_KEY_ONLY`, con 409
    `LLM_FUNCTION_TEACHER_KEY_ONLY` en el asistente; el moderador apagado o sin modelo, con 409
    `LLM_FUNCTION_MODERATOR_UNAVAILABLE` para el tutor y el agente. `moderator` no admite `TEACHER_KEY_ONLY`. Sin fila de
    modo rige `ORGANIZATION`: todo como hoy.
11. **Tope de tokens por desafío.** Prácticos congela el tope del nivel y lo manda en `attempt_context.token_cap`
    (ausente o `null` = sin tope). Se compara contra los tokens del modelo y del clasificador de todos los pasos del
    intento en ese nivel y solo cuando el paso empieza un turno; superado, 409 `LLM_ASSISTANT_TOKEN_CAP_REACHED`. Vale
    para cualquier key y no tiene respaldo. Tope y compuerta se resuelven en la admisión, antes de la cuota diaria y de
    abrir el stream: con SSE llegan como respuesta HTTP normal, sin eventos.
12. **Clasificador con contador único (decisión 9).** El clasificador de intención y el paso comparten un solo contador
    por nivel y el clasificador queda atribuido al intento y al nivel (sus tokens salen en `usage`). En
    `SOCRATIC_TUTOR`, si el clasificador no puede correr por presupuesto, caída o timeout, el paso se corta antes de
    llamar al modelo con 409 `LLM_ASSISTANT_CLASSIFIER_UNAVAILABLE`; una respuesta ilegible o de baja confianza no corta.
    En `ASSISTED` y `AGENT` el paso sigue sin clasificar.
13. **Endurecimiento.** Formato y largo de la key se validan antes de llamar al proveedor (422), las altas y pruebas de
    conexión tienen un límite por hora (429 con `Retry-After`), los cuerpos de la key rechazan campos desconocidos
    (`additionalProperties: false`) y el listado de keys del curso sale del padrón en Courses.

14. **Alcance de la compuerta y continuación verificada.** La compuerta de función (decisión 10) corre para toda llamada
    de función `tutor` o `code_agent` en el gateway, no solo en el asistente: el tutor del curso, el chat RAG, el agente
    de chat y las menciones también pueden responder 409 `LLM_FUNCTION_*` (documentado en OpenAPI 4.78.0). Un paso del
    asistente solo cuenta como continuación si hay un turno abierto cuyo último paso terminó con `tool_calls`; el rol
    del último mensaje que manda el cliente no basta, porque terminar cada pedido con un mensaje de herramienta saltaría
    el tope (decisión 11) y el clasificador (decisión 12). El clasificador del asistente tiene su propio timeout
    (`llm.assistant.intent-classifier.timeout-ms`, 2500 ms) y el tutor de curso conserva 1500 ms.

Consecuencia de contrato: OpenAPI 4.78.0. `attempt_mode` vuelve a ser un string abierto; el booleano que decía si el
turno siguiente podía usar el sistema se reemplazó por `next_turn_source`.

Checklist manual para habilitar proveedores y modelos (Gemini, AC-59, AC-L5): [byok-habilitacion-de-proveedores-y-modelos](../../06-operacion-calidad-y-pruebas/byok-habilitacion-de-proveedores-y-modelos.md).
