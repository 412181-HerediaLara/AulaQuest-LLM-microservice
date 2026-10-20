# G03 Corrector: cuota propia del juez (H02 · T5) y plazo del camino con IA — 2026-10-18

Registro del «PR A» de LLM-EP12-H02 (corrector de preguntas abiertas para Tema 04, camino con IA). No
agrega migraciones, no cambia OpenAPI ni AsyncAPI y no agrega dependencias.

## 1. Cuota propia del juez (T5)

**Regla anterior:** el juez del corrector invocaba por el AI Gateway como función `EVALUATOR` y gastaba
del mismo presupuesto diario que el evaluador del uso de IA (`GatewayBudget`, 2000 llamadas y USD 20
por día UTC). Un pico de correcciones podía dejar sin presupuesto al evaluador, y al revés.

**Regla vigente** (decisión del usuario: presupuesto propio), con el mismo mecanismo que la moderación
social (MOD-H08):

| Tema | Regla vigente |
|---|---|
| Función del gateway | `ModelFunction.OPEN_ANSWER_GRADER`. El juez la usa en su `Target`, así que presupuesto, registro (`ai_call_log.function_key`) y alertas van por ella. |
| Modelo | El mismo que antes: el asignado a `evaluator` (global o del curso, ADR-027). El pedido al proveedor sigue saliendo como `EVALUATOR`. `OPEN_ANSWER_GRADER` no es asignable (`assignable() == false`), así que no entra en `function_model_config` ni en sus CHECK. |
| Límite diario | Por defecto 2000 llamadas y USD 5 (superado: desde el [registro del 2026-10-19](2026-10-19-g03-corrector-embeddings-presupuesto.md), #240, el presupuesto cubre también los embeddings y el límite es de 6000 llamadas), configurable con `llm.gateway.budget.limits.open-answer-grader` (`LLM_GATEWAY_BUDGET_OPEN_ANSWER_GRADER_MAX_CALLS`, `LLM_GATEWAY_BUDGET_OPEN_ANSWER_GRADER_MAX_COST_USD`). Valores provisorios: ajustarlos con el volumen real. |
| Agotado | El gateway corta antes de llamar al proveedor (`BUDGET_EXCEEDED` en el registro). El juez lo informa como `AiCorrectionUnavailableException` y el corrector cae al resultado sin IA con `needs_review: true`, igual que ante una caída del proveedor. El evaluador conserva su presupuesto. |
| Reinicio | `GatewayBudgetRestorer` reconstruye el contador del día desde `ai_call_log`, como el de cualquier otra función. |
| Uso administrativo | `GET /admin/gateway/usage` suma una fila `OPEN_ANSWER_GRADER` en `budgets` (el esquema ya admite cualquier `function`: no cambia el contrato). |

**Qué no cambia (a propósito):**

- **Embeddings:** la similitud sigue en el presupuesto de la función `embedding`, compartido con el RAG.
  Moverla exigía cambiar `EmbeddingInvocationService`, que usan el RAG y el tutor. Queda reportado.
- **Breaker y costo:** el juez conserva la clave de proveedor de su despliegue, así que el precio por modelo
  (`ai_model_price`) y el registro por proveedor siguen exactos. La moderación usa claves propias porque sus
  proveedores no tienen despliegue; acá una clave inventada perdería el precio del modelo. El breaker del juez
  ya era distinto del evaluador cuando el despliegue tiene credencial (el evaluador lo arma con `credentialId`,
  el juez no); que el juez también lo use queda como mejora aparte.
- **Política versionada del evaluador:** `llm.gateway.budget.evaluator.*` siembra `gateway_budget_policies` para
  las reservas de calibración y no intervenía en el juez. No se toca.

## 2. Plazo de todo el camino con IA

**Regla anterior:** cada llamada al AI Gateway tenía hasta `llm.open-answer.ai.timeout` (20 s), con los
reintentos de la política (3 intentos). El camino encadena hasta tres llamadas (consulta y lote de
embeddings, y el juez), así que podía pasar holgado los 25 s del API Gateway. Un `504` no perdía la
corrección (queda guardada bajo la `Idempotency-Key` y Tema 04 reintenta con la misma clave), pero sumaba
reintentos y demora.

**Regla vigente** (decisión del usuario: plazo total, opción A):

| Tema | Regla vigente |
|---|---|
| Plazo | `llm.open-answer.ai.deadline` (`LLM_OPEN_ANSWER_AI_DEADLINE`, 15 s por defecto) para todo el camino: similitud y juez, con sus reintentos. Corre desde que la corrección entra al camino con IA, antes de consultar el modo del curso y la bolsa, así que esas consultas también descuentan. |
| Validación | Con el camino encendido, el plazo tiene que ser positivo y **menor que 25 s** (el corte del API Gateway), `timeout` positivo y **no mayor que el plazo**, y `judge-min-time` **positivo** y menor que el plazo. Si no, el servicio no arranca. |
| Juez | Recibe lo que dejó la similitud. Si queda menos que `llm.open-answer.ai.judge-min-time` (`LLM_OPEN_ANSWER_AI_JUDGE_MIN_TIME`, 2 s por defecto), no se lo llama: un juez que no llega a responder igual gasta. Queda el resultado sin IA con `needs_review: true`. |
| Timeout por intento | `llm.open-answer.ai.timeout` (`LLM_OPEN_ANSWER_AI_TIMEOUT`) es el tope de cada intento y **baja de 20 s a 8 s** por defecto: con 20 s y un plazo de 15 s, el tope nunca tenía efecto. El plazo manda sobre el total; cada intento espera lo que sea menor entre el tope y lo que queda. Un `LLM_OPEN_ANSWER_AI_TIMEOUT=20s` heredado, con el camino encendido, ahora impide arrancar. |
| AI Gateway | `GatewayExecutor.run(spec, deadline)` es aditivo: acota cada intento a lo que queda, no lanza un intento ni un reintento con menos de 100 ms (`LegacyGatewayExecution.MIN_ATTEMPT_TIME`: vencería seguro y solo dejaría una llamada perdida), no reintenta si el plazo no alcanza para el backoff ni si vence mientras se espera (un backoff que se pasa de su margen no llama al proveedor sin tiempo) y, sin tiempo al empezar, no llama al proveedor ni deja fila en el registro de uso (no hubo llamada que contar). Un intento **acortado por el plazo** que vence libera el permiso del circuit breaker en lugar de contar como falla, como hace el tutor (`Availability.IGNORE`): el breaker es por proveedor y credencial, y el juez comparte el del evaluador, así que un pico de correcciones en zona gris no lo abre sin que el proveedor esté caído. Un timeout con el tope completo y las fallas del proveedor siguen contando igual, también si después el plazo corta el reintento. La fila `TIMEOUT` de ese intento sí queda, porque hubo una llamada real. Con plazo, el mensaje de timeout dice «superó el tiempo disponible» y no atribuye el corte al timeout configurado. `run(spec)` no cambia, así que el evaluador, el RAG, el generador y la moderación siguen igual. |
| Reuso | El plazo cumple el puerto `OperationDeadline` del plazo de la cadena del tutor (EP-02). El juez no lo pasa entero al proveedor: arma un `timedCall` como el del tutor, que recibe el tiempo efectivo del intento (el menor entre lo que queda y el tope) y lleva `providerRetriesAllowed=false`, así que un intento que el Gateway corta no sigue vivo ni reintenta por su cuenta (tercera revisión: antes `LangChain4jModelAdapter` usaba todo el plazo restante como timeout HTTP). Los embeddings, sin `timedCall`, siguen acotando solo la espera del Gateway. El perfil de ejecución del tutor (`runTutor`/`TutorOperation`) no se reusa: solo admite la función `TUTOR` y lleva contadores de candidatos que el corrector no tiene. |
| Embeddings | `EmbeddingInvocationService` suma `embed` y `embedBatch` con plazo; las firmas sin plazo, que usan el RAG y el tutor, no cambian. |
| Contrato | No cambia: el corte por plazo sale como cualquier caída de la IA (`correction_path: NO_AI`, `needs_review: true`). |

**Documentación en el código (revisión del PR #232):** `OpenAnswerAiProperties` se documenta con
comentarios `//` y no con Javadoc, como `RagBenchmarkRunResponse`: Checkstyle exige un `@param` por componente
del record y PMD `CommentSize` limita el Javadoc a 6 líneas, y el record tiene 8 componentes. Por el mismo
límite, y porque Checkstyle no cuenta un import usado solo en `@throws`, los puertos `OpenAnswerJudgePort` y
`OpenAnswerSimilarityPort` siguen anunciando `AiCorrectionUnavailableException` en un comentario `//`.

**Riesgos de operación (tercera revisión del PR #232):**

- **Rollback.** Una versión sin `OPEN_ANSWER_GRADER` falla en `ModelFunction.valueOf` al leer filas de esa
  función, tanto en `ai_call_log` (`AiCallLogRepository`) como al restaurar el presupuesto al arrancar
  (`GatewayBudgetRepository`). Antes de volver a una versión anterior hay que revisar si existen esas filas
  y limpiarlas.
- **Cobro económico.** El juez cuenta como `OPEN_ANSWER_GRADER`, no como `EVALUATOR`. Si
  `llm.gateway.economy.enabled-functions` incluye `EVALUATOR`, hay que sumar `OPEN_ANSWER_GRADER`: si no, el
  juez queda afuera del cobro y de la protección de saldo.
- **`judge-min-time`.** Tiene que cubrir la latencia p95 del juez. Con menos, se lo llama con un intento que
  no llega a responder y se gasta cuota igual.

## 3. Evidencia de prueba

- `GatewayOpenAnswerJudgeTest`: el juez cuenta en `OPEN_ANSWER_GRADER` y no en `EVALUATOR`, con el pedido al
  proveedor todavía como `EVALUATOR`; con su presupuesto agotado no llama al proveedor y el evaluador sigue
  disponible.
- `GatewayBudgetFunctionsTest`, `GatewayBudgetPropertiesTest`, `ModelFunctionAssignableTest`: contador propio,
  límite leído del `application.yml` y función no asignable.
- `OpenAnswerGraderQuotaIT`, contra PostgreSQL real con el juez real y el modelo fake del evaluador: la llamada
  del juez queda en `ai_call_log` como `OPEN_ANSWER_GRADER` con el dominio del corrector; con el presupuesto
  agotado la respuesta es `NO_AI` con `needs_review: true`, queda una fila `BUDGET_EXCEEDED` y el contador del
  evaluador no se mueve.
- `GatewayBudgetRestoreTest` y `OpenAnswerGraderQuotaIT`: un reinicio rearma el contador de
  `OPEN_ANSWER_GRADER` desde `ai_call_log`; el juez sigue agotado y el evaluador no hereda su consumo.
- `GatewayDeadlineRunTest`: sin tiempo no se llama al proveedor, no se gasta presupuesto ni queda fila en el
  registro; un corte del plazo no suma falla al breaker, pero un timeout con el tope completo o una falla del
  proveedor dentro del plazo sí lo abren, también cuando el plazo corta un reintento posterior; con
  `timedCall`, el proveedor recibe el menor entre lo que queda y el tope; cada intento espera
  lo que queda (un proveedor lento se corta antes de su timeout); sin tiempo para el backoff, o si el plazo
  vence durante el backoff, no se reintenta;
  con tiempo de sobra conserva los reintentos; sin plazo es la ruta de siempre.
- `AiCorrectionRefinerTest`: la similitud arranca con todo el plazo y el juez recibe lo que ella dejó; con
  menos que el mínimo no se llama al juez y queda sin IA; con justo el mínimo, sí; una consulta lenta del
  modo del curso también descuenta del plazo.
- `OpenAnswerAiDeadlineTest`: el `application.yml` real enlaza 15 s y 2 s y arranca con el camino encendido;
  un plazo de 25 s o más, cero, negativo o ausente no arranca; un tope por intento mayor que el plazo (como
  los 20 s anteriores) no arranca; el mínimo del juez tiene que ser positivo y entrar en el plazo; con el camino apagado no se valida; el reloj nunca da negativo.
- `GatewayOpenAnswerJudgeTest`, `EmbeddingOpenAnswerSimilarityTest`, `EmbeddingInvocationServiceTest`: el plazo
  llega al Gateway; el proveedor del juez recibe solo el tiempo del intento, sin reintentos propios; sin tiempo, ni el juez ni los embeddings llaman al adaptador. Con el servicio
  y el Gateway reales, si la consulta se come el plazo, el lote no llama al adaptador ni deja fila en el
  registro de `EMBEDDING`.
- `OpenAnswerAiDeadlineIT`, contra PostgreSQL real con el juez real: con una similitud que deja menos que el
  mínimo, la respuesta es `NO_AI` con `needs_review: true` y el juez no queda en `ai_call_log`; con tiempo, sí
  se llama.

Los resultados del gate completo se informan en la entrega, no en este documento.
