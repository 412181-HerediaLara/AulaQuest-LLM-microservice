# ADR-034 — BYOK del alumno en el asistente por niveles

Estado: propuesto con la key propia del alumno para `/assistant/steps` (rama `feat/student-assistant-key`).
Fecha: 2026-11-12.
Relacionados: ADR-027 (keys en Vault y configuración por curso), ADR-029 (key personal del docente),
ADR-031 (economía por partidas), ADR-033 (asistente por niveles y código del alumno al proveedor).

## Contexto

Un curso puede querer que el alumno pague su propio uso del asistente de código (`ASSISTED` y `AGENT`) con su
key de OpenAI o Gemini, en lugar de los créditos de la plataforma. ADR-029 solo admite la key personal del
**docente**, que nunca aplica al asistente. Hace falta un camino para la key del **alumno** sin aflojar ninguna
otra regla del asistente: prompt, herramientas, filtro de salida, clasificador, topes por paso y cuotas diarias
quedan idénticos.

## Decisiones

1. **Activación por datos, sin flag.** La key del alumno se usa solo si el curso tiene una política
   (`course_student_key_policy`) con modo de práctica distinto de `SYSTEM_ONLY` y el alumno cargó una key. Sin política el
   comportamiento es el de siempre, byte a byte. Borrar la política o volverla `SYSTEM_ONLY` es el interruptor
   inmediato del curso para el turno siguiente.
2. **Solo en práctica.** Únicamente un intento cuyo `attempt_mode` es exactamente `PRACTICE` puede usar la key
   del alumno. `ASSESSMENT` (y cualquier otro valor, vacío o nulo) usa siempre la key del sistema; la política
   no admite otro modo de evaluación. `SOCRATIC_TUTOR` tampoco la usa.
3. **Alcance de credencial `STUDENT`.** La key del alumno es una fila de `provider_credentials` con alcance
   `STUDENT` (secreto en el Vault, `owner_user_id` = alumno, siempre con organización) enlazada desde
   `student_assistant_key`. Para el proveedor OpenAI el servidor fija la URL base (`https://api.openai.com/v1`); el
   alumno no puede elegir un destino. El Gateway solo admite una credencial `STUDENT` si el dueño es el alumno de
   la llamada, el dominio es `ASSISTANT`, la función es `TUTOR` o `CODE_AGENT` y la fila de `student_assistant_key`
   existe para ese alumno en la organización del contexto. La key personal de un docente sigue sin aplicar al asistente.
4. **Proveedores admitidos: OpenAI y Gemini.** Anthropic queda fuera: no tiene una forma de pedir, por llamada, que
   no se guarde el intercambio. La lista permitida está en el código; la configuración solo puede achicarla.
5. **Credencial fija por turno.** Prácticos envía `turn_id` y el modo `student_key_mode` que congeló al abrir el
   intento. El primer paso de un turno decide la credencial y la registra (`assistant_turn_credential`); los pasos
   siguientes la usan tal cual aunque cambien la política o el estado de la key. Si la key del turno desapareció, el
   paso responde `STUDENT_KEY_REQUIRED`: nunca se pasa al sistema a mitad de un turno. Si la key falla no hay
   respaldo dentro del turno; el turno siguiente vuelve a decidir (`STUDENT_THEN_SYSTEM` cae al sistema,
   `STUDENT_ONLY` repite el error con la razón de la key).
6. **El curso fija el modelo.** Por cada proveedor la política fija un despliegue del sistema; la llamada del
   alumno usa el `model_id` de ese despliegue (con su perfil y topes) y la credencial del alumno. Con varios
   proveedores gana el de menor posición que tenga una key usable.
7. **Sin almacenamiento en el proveedor.** Toda llamada con una credencial `STUDENT` lleva la marca
   `forbidProviderStorage`; el adaptador de OpenAI agrega `"store": false` al cuerpo; el de Gemini no manda nada, porque
   `generateContent` no tiene ese campo y responde 400. Con cualquier otra
   credencial el cuerpo no cambia.
8. **Fuera de los créditos de la plataforma.** La llamada no pasa por `IndividualBudgetInvocation`, corre como
   llamada personal (`PersonalKeyCall`: sin topes ni cobro de la plataforma) y `ai_call_log` registra
   `credential_scope = STUDENT`, excluido de los consumos de créditos y de topes del sistema. Las cuotas diarias de
   pasos del asistente no cambian.
9. **Errores sin texto del proveedor.** Un fallo de la key responde 424 `LLM_STUDENT_KEY` con `reason` y
   `fallback_next_turn`, nunca 429 y nunca con texto del proveedor. `INVALID` y `QUOTA` marcan la key `FAILING`;
   `FAILED` (5xx, timeout, otros) solo anota la falla y la key sigue activa.

## Consecuencias

- El código del alumno ya salía al proveedor del curso (ADR-033); con la key propia sale al proveedor del alumno, por
  lo que el alumno acepta una versión del consentimiento antes de guardar la key y Prácticos solo ofrece el modo cuando
  el curso lo habilita.
- La respuesta del asistente suma `provider`, `model` y `credential_scope` (`SYSTEM`, `COURSE`, `STUDENT`) y el error
  424 suma `reason` y `fallback_next_turn`; todo aditivo.
- Dos permisos nuevos en el catálogo: `llm.assistant-key.manage` (el alumno gestiona su key) y
  `llm.student-key-policy.manage` (el docente ve y cambia la política y el estado de las keys del curso).
- Agregar otro proveedor exige que permita no guardar el intercambio por llamada y revisar esta decisión.
