# ADR-034 — BYOK del alumno en el asistente por niveles

Estado: propuesto con la key propia del alumno para `/assistant/steps` (rama `feat/student-assistant-key`), ampliado
el 2026-11-12 con el BYOK unificado (OpenAPI 4.78.0).
Fecha: 2026-11-12.
Relacionados: ADR-027 (keys en Vault y configuración por curso), ADR-029 (key personal del docente),
ADR-031 (economía por partidas), ADR-033 (asistente por niveles y código del alumno al proveedor).
Modificada parcialmente por ADR-036 (catálogo BYOK sin credencial de la organización).

## Contexto

Un curso puede querer que el alumno pague su propio uso del asistente (tutor socrático, `ASSISTED` y `AGENT`) con su
key de OpenAI o Gemini, en lugar de los créditos de la plataforma. ADR-029 solo admite la key personal del
**docente**, que nunca aplica al asistente. Hace falta un camino para la key del **alumno** sin aflojar ninguna
otra regla del asistente: prompt, herramientas, filtro de salida, clasificador y topes por paso
quedan idénticos. (Las cuotas diarias de pasos se eliminaron en 2026-11 para todas las keys: el asistente no tiene
tope de cantidad de pasos; ver `docs/contracts/assistant-steps.md`.)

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
   (`STUDENT_THEN_SYSTEM` cae al sistema, `STUDENT_ONLY` repite el error con la razón de la key). El modo congelado
   se afloja en vivo según el curso: ver decisión 28.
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
   `credential_scope = STUDENT`, excluido de los consumos de créditos y de topes del sistema. El asistente no tiene
   tope de cantidad de pasos con ninguna key (la cuota diaria de pasos se eliminó en 2026-11).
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
    para cualquier key y no tiene respaldo. Tope y compuerta se resuelven en la admisión, antes de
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

## Enmienda 2026-11-16 — BYOK con cualquier proveedor

15. **El proveedor sale de lo que el ADMIN habilitó.** Se reemplaza la lista fija (`openai`, `gemini`) por los modelos
    de chat con credencial activa que el ADMIN marca en `/admin/byok-models`, de cualquier adaptador instalado
    (`openai-compatible` con su host, `gemini`, `anthropic`). La URL con la que sale la key del alumno es siempre la del
    despliegue del ADMIN: el alumno nunca la manda. La key se guarda por (organización, alumno, proveedor) y el
    identificador del proveedor es estable y apto para URL: `openai` (`api.openai.com`), `gemini`, `anthropic` o el
    host del servicio compatible con lo que no sea letra o dígito pasado a guion (`api-groq-com`; un host largo se corta y
    lleva un hash; máximo 32 caracteres, como la columna). Las keys ya guardadas (`openai`, `gemini`) siguen válidas.
    `llm.student-keys.admitted-providers` vacío admite todos menos `gemini` (apagado hasta listarlo: su retención no
    se confirmó); con valores es una lista permitida de identificadores. Anthropic deja de estar excluido.
16. **Retención por modelo.** Cada modelo marcado declara `retention_class` (`FORCED_NO_STORE`, `NOT_VISIBLE_TO_OWNER`,
    `OWNER_VISIBLE_POSSIBLE`, `UNKNOWN`; por defecto `FORCED_NO_STORE` solo en `api.openai.com`) y el ADMIN puede
    aceptarlo para `ASSISTED` y `AGENT` (`accepted_for_assisted_levels`, con quién y cuándo). Un modelo `UNKNOWN` u
    `OWNER_VISIBLE_POSSIBLE` sin esa aceptación solo atiende al tutor socrático; en los otros niveles la key se saltea
    (`retention_not_allowed`). `store:false` solo se manda a `api.openai.com`: a otro host no se manda, porque no hay
    garantía de que lo respete ni de que no lo rechace. El consentimiento `byok-v1` no cambia de versión; la clase viaja
    en `admitted_providers[].retention_class` para que el front la explique. Subir la versión del consentimiento
    (`llm.student-keys.consent-version`) obliga a todos los alumnos a aceptarlo de nuevo y queda a criterio del
    dueño del producto cuando se habilite el primer proveedor con retención no forzada.
17. **Anti-SSRF.** Solo https (http con `llm.student-keys.allow-insecure-http=true`, solo desarrollo y tests); nombres
    internos, IP literales no públicas y hosts que resuelven a loopback, redes privadas, link-local o metadatos se rechazan al
    ofrecer el proveedor y en cada llamada, sobre las direcciones resueltas; el host de la key es el del despliegue;
    las redirecciones no se siguen. Riesgo aceptado: el cliente HTTP del JDK vuelve a resolver al conectar; se
    mitiga con la caché de nombres del JDK entre la verificación y la conexión, no con conexión a la IP verificada.
18. **Prueba de la key por adaptador.** `GET /models` cuando existe; para los hosts sin `/models`, el ADMIN marca el
    modelo con `probe_mode = CHAT_1_TOKEN` y la prueba es una inferencia de un token con ese modelo. El prefijo de la
    key solo se valida de los proveedores conocidos (OpenAI, Anthropic, Groq, OpenRouter, DeepSeek); Gemini y los
    demás solo validan el largo, así no se rechazan formatos nuevos (por ejemplo `AQ.` de Gemini).
19. **Solo la falla del proveedor cuenta contra la key.** Una excepción interna, un tope de presupuesto o de plazo, el
    guardrail, una cancelación o la compuerta de función ya no marcan la key ni suman a su racha de fallas.
20. **No ofrecer BYOK donde no aplica.** Si la función del nivel está apagada, sin moderador o en `TEACHER_KEY_ONLY`,
    `effective[]` y la vista del alumno marcan `byok_applicable=false` y el modo que Prácticos congela es `SYSTEM_ONLY`
    (`GET /assistant/student-key-mode`). Los 409 de la compuerta mantienen su código y suman un `detail` explicativo y
    `params.function` / `params.mode`. La key personal del docente para el asistente no cambia: con `TEACHER_KEY_ONLY`
    el asistente sigue respondiendo 409.

Consecuencia de contrato: OpenAPI 4.82.0 (aditivo; `provider` pasa de enum a patrón y `practice_mode` de las vistas pasa
a ser el modo que rige) y migración V270.

## Actualización 2026-11-19: interruptores y tutor fuera

21. **Interruptor de la organización.** El ADMIN prende o apaga las keys de alumnos de su organización
    (`GET`/`PUT /admin/student-keys/settings`). Sin fila está apagado y, apagado, ningún alumno usa su key: todo curso
    rige como `SYSTEM_ONLY` y nunca se corta con 424 por este motivo. Las keys ya guardadas no se borran; apagar es
    reversible sin perder nada.
22. **Se prende con el Agente de código en cualquier modo menos `OFF`.** Con el Agente de código apagado, la primera
    lectura del interruptor que ve ese `OFF` vigente lo apaga de verdad (`disabled_reason = CODE_AGENT_OFF`) y lo deja
    bloqueado (`locked`) mientras el agente siga apagado. Un `OFF` programado y todavía no vencido no bloquea. Cuando el
    agente vuelve, el interruptor sigue apagado hasta que un ADMIN lo prenda: volver el agente no lo prende solo. Un
    `GET` no crea fila cuando la organización nunca lo configuró.
23. **Bloqueado no se toca.** Mientras está bloqueado, prender el interruptor, cambiar el interruptor de un proveedor,
    reemplazar las marcas de modelos y dar de alta o de baja un modelo del catálogo responden 409
    `STUDENT_KEYS_LOCKED_BY_CODE_AGENT` con el detalle que pide prender el Agente de código. Apagar el interruptor
    responde 200 sin cambios.
24. **Interruptor por proveedor.** Cada organización decide qué proveedores ofrece a sus alumnos
    (`GET /admin/student-keys/providers` y `PUT /admin/student-keys/providers/{provider}`); sin fila, habilitado. Un
    proveedor deshabilitado no se ofrece aunque tenga modelos marcados; las marcas no se tocan. El ADMIN ve todos los
    proveedores que admite la regla del servidor, incluido `chatgpt-codex` aunque no tenga modelos. La regla de servidor
    (`llm.student-keys.admitted-providers`) sigue siendo el límite duro.
25. **El tutor socrático no usa keys de alumnos.** La migración V295 borra sus marcas y sus modelos de curso; el ADMIN
    ya no puede marcarlos (`tutor_enabled: true` responde 422) ni el docente fijarlos (`function: tutor` responde 422),
    ambos con `errors[].code = BYOK_TUTOR_NOT_ALLOWED`. El turno `SOCRATIC_TUTOR` sale siempre por la cadena del
    sistema (docente u organización), aunque el curso esté en `STUDENT_ONLY`, y su `byok_applicable` es siempre falso.
    `tutor_enabled` queda en la respuesta, siempre en `false`, por compatibilidad.
26. **El curso ve el estado de la organización.** La política del curso suma `organization_enabled` y
    `organization_locked_reason` para que el docente vea por qué no se ofrece la key del alumno. Con la organización
    apagada, `admitted_providers` y `available_models` vienen vacíos, `effective[].byok_applicable` es falso en los tres
    niveles y el modo que rige es `SYSTEM_ONLY` aunque lo guardado siga siendo `STUDENT_THEN_SYSTEM` o `STUDENT_ONLY`.
27. **El alumno ve el aviso.** `GET /me/assistant-key` suma `student_keys_enabled`. Con la organización apagada,
    `GET /me/assistant-key/courses` devuelve `practice_mode: SYSTEM_ONLY`, `byok_available: false` y
    `admitted_providers: []`, y `configured_practice_mode` sigue mostrando lo que guardó el docente.
28. **El modo se afloja en vivo (solo de `STUDENT_ONLY` a `STUDENT_THEN_SYSTEM`).** 2026-11-20. El modo que Prácticos
    congela al abrir el intento (decisión 5) dejaba a un alumno sin key cortado aunque el profesor ya hubiera pasado el
    curso a `STUDENT_THEN_SYSTEM`. Desde el turno siguiente, un intento congelado en `STUDENT_ONLY` se trata como
    `STUDENT_THEN_SYSTEM` si el curso hoy está en ese modo. Nunca se endurece (congelado `STUDENT_THEN_SYSTEM` con
    curso hoy `STUDENT_ONLY` se mantiene) ni se empieza a cobrar a la key de un alumno congelado en `SYSTEM_ONLY`.
    Curso en `SYSTEM_ONLY`, sin política o con la organización apagada: sin cambios. Un turno con credencial ya fijada
    conserva su decisión. Prácticos no cambia.
29. **Los modelos fijados que la organización deshabilita se conservan en el curso.** 2026-11-20. Guardar la política
    del curso rechazaba todo el pedido si traía un modelo ya fijado que el ADMIN había dejado de marcar, y el docente no
    lo veía para quitarlo. Ahora un modelo que el curso ya tenía fijado (mismo proveedor, función y despliegue) se
    conserva en su posición y vuelve con `valid: false`; la cadena lo saltea. Un modelo nuevo no habilitado sigue
    respondiendo 422, y el que el docente no manda se borra. Además, `PUT /admin/byok-models` responde 422 si una marca
    trae la aceptación de la retención sin función habilitada y el modelo no estaba aceptado: la aceptación se guarda
    junto con la habilitación; apagar un modelo pierde su aceptación.

Consecuencia de contrato de las decisiones 28 y 29 (2026-11-20): OpenAPI 4.111.0 (CAMBIA), sin migración.

Consecuencia de contrato: OpenAPI 4.108.0 (CAMBIA) y migración V295. Los textos nuevos que llegan a una persona no
mencionan la sigla BYOK.
