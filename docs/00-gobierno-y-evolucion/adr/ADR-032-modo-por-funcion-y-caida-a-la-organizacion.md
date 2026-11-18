# ADR-032 — Modo por función y caída a la organización

- **Estado:** Propuesto (2026-11-09). Plan `plan-modos-funciones-ia`.
- **Fecha:** 2026-11-09.
- **Origen:** plan `plan-modos-funciones-ia`, verificado contra `develop` de tpi-llm `fdb773ba2`. Sus correcciones están en `docs/registro/2026-11-09-modos-por-funcion.md`.
- **Relación con otros ADR:** enmienda [ADR-029](ADR-029-key-personal-del-docente-en-mas-funciones.md) en S3 ("sin interruptores por función"), en §4, §8 y §9/D1, y en otros puntos que se detallan en "Enmiendas a ADR-029". Parte de la decisión de [ADR-027](ADR-027-api-keys-en-vault-y-configuracion-por-curso.md) sobre las keys de la organización.
- **Migraciones:** numeración por orden de merge (M1 a M5). Los números esperados son V221 a V225 (tpi-llm) y V137 (tpi-notifications); se fijan al mergear cada PR.
- **Contrato:** OpenAPI y AsyncAPI solo aditivos. La versión de OpenAPI se fija al mergear cada PR de backend; al 2026-11-09 la base es 4.64.0.
- **Numeración:** ID local de la carpeta `adr/`; sigue a ADR-031.

## Contexto

Hoy una función de IA (tutor, agente, moderador, correctores, generador, evaluador, embeddings) no se puede apagar por organización desde la API: `function_model_config.enabled` existe pero no tiene endpoint. La key personal del docente es un override optimista que siempre cae a la key de la organización, y en `ModelInvocationService` el orden de chequeo entre la key personal y `enabled` no es el mismo en el tutor que en el resto.

El plan sumó estos huecos:
- si el docente deja el curso, su key sigue pagando;
- cualquier editor puede desactivar la key de otro;
- las keys USER pueden quedar sin organización;
- no hay avisos in-app para el docente ni para el admin.

El ADMIN de cada organización es quien decide si una función usa la key de la organización, la key del docente o ninguna, y si la key de la organización sirve de respaldo. Las keys pertenecen a una organización: TUP no usa la de UBP, ni un docente la de otro.

## Decisión

1. **Lo configura el ADMIN de cada organización**, que ya tiene `llm.catalog.write` (tpi-users V202). "Plataforma" equivale a organización.
2. **Tres modos por función:**
   - `ORGANIZATION`: sirve la key de la organización y, si existe, la key personal del docente, que tiene prioridad.
   - `TEACHER_KEY_ONLY`: solo sirve la key personal del docente.
   - `OFF`: la función no responde, ni siquiera con key personal.

   Aplica a todas las funciones, incluidos MODERATOR y EMBEDDING. `SOCIAL_MODERATION*` queda fuera: es de toda la plataforma y sigue siempre en ORGANIZATION.
3. **Fallback a la key de la organización:** sí o no por función, con un tope opcional de USD por curso y período. Vale en ORGANIZATION y en TEACHER_KEY_ONLY. Sin fallback, la función se corta.
4. **Sin moderador disponible, tutor y agente quedan bloqueados** (fail closed). El admin ve el impacto antes de guardar.
5. **EMBEDDING con key docente:**
   - el índice queda atado al modelo que lo creó, y cambiar de modelo dispara un reindexado que paga la key nueva;
   - si la key se cae, el RAG degrada a búsqueda léxica y el tutor sigue.
6. **Varios docentes:**
   - una sola key activa por (curso, función); solo el dueño, el GESTOR o el ADMIN la desactiva;
   - otro docente puede reemplazarla con confirmación, y el dueño recibe aviso;
   - si el dueño deja el curso, la activación se apaga sola y se avisa.
7. **Cambios a TEACHER_KEY_ONLY u OFF:** con fecha efectiva (ahora o programada, por defecto +7 días) y con aviso. El cambio a ORGANIZATION es inmediato.
8. **Correcciones asíncronas sin key ni fallback:** quedan "pendiente de IA", se reintentan cuando la key vuelve y, al vencer el plazo (72 h, configurable), pasan a corrección manual.
9. **Tope por alumno:** lo fija el docente al activar, por período. Al llegar se aplica el fallback si está habilitado; si no, se corta para ese alumno.
10. **Términos de uso de datos:** el docente los acepta al activar, en una versión registrada y auditada. No se muestra nada al alumno.
11. **EVALUATOR en TEACHER_KEY_ONLY:** la calibración del curso corre y se paga con la key del docente. Cambiar de modelo obliga a recalibrar.
12. **Volver a ORGANIZATION:** las keys de docente siguen con prioridad y se avisa a sus dueños.
13. **Créditos comprados en Mercado:** fuera de alcance.
14. **Avisos:** solo in-app.
15. **Aislamiento entre organizaciones obligatorio,** también para keys USER.
16. **Baja lógica siempre:** ningún DELETE borra el recurso; lo desactiva y deja quién, cuándo y por qué.

### Default sin fila de política

Sin fila de política rige ORGANIZATION con fallback activado, salvo GENERATOR, que hoy ya no cae. Es exactamente el comportamiento actual, así que desplegar el plan no cambia nada hasta que un ADMIN configure una política. En ORGANIZATION con fallback desactivado, si la key del docente falla, la función se corta; el docente la recupera desactivando su key.

### Dependencia del moderador (fail closed)

TUTOR y AGENT resuelven primero MODERATOR. Si MODERATOR queda UNAVAILABLE, la llamada responde `DEPENDENCY(MODERATOR)` y el tutor y el agente quedan bloqueados para ese curso. El diálogo de impacto tiene que mostrar cuántos cursos quedan sin tutor antes de guardar.

### Fallback con tope

- El fallback a la organización se habilita por función. Si tiene tope, se reserva en el ledger `llm.course_fallback_spend` con reserva atómica (`UPDATE … WHERE spent + reserved + ? <= cap`).
- La reserva se libera si la llamada no generó y se ajusta al costo real cuando termina. Ante un timeout o un resultado incierto se cobra lo reservado.
- Una llamada que cae a la organización pasa por la economía de siempre (bolsa del curso y saldo del alumno en `TutorEconomicGate`). El tope de fallback se suma a esos límites, no los reemplaza.
- `ai_call_log.routing_reason` registra PERSONAL, ORG u ORG_FALLBACK.

### Dependencia de la key y tope por alumno

- Con `student_cap_usd` definido en la activación, manda ese tope, por período. Sin definir, sigue la regla actual (`student_ai_allocation`).
- El tope por alumno solo aplica donde la llamada lleva alumno: tutor (con su clasificador), agente y evaluador. Los correctores y el generador no tienen tope por alumno.

### Baja lógica y aislamiento

- Las bajas de activaciones (`delete`, reemplazo, borrado por credencial, por modelo y por dueño) pasan a `enabled=false` con `deactivated_at`, `deactivated_by` y `deactivation_reason`.
- Los índices únicos "uno por curso" pasan a ser parciales (`WHERE enabled`).
- Las lecturas filtran por `enabled`.
- Una key personal pertenece a una sola organización. Con activaciones en una organización, esa; con activaciones en dos, la de la activación más reciente, y las de la otra se desactivan con aviso. Sin activaciones, la del docente según tpi-users si tiene una sola. Si no se puede decidir, la key queda sin organización y no se puede activar hasta que el docente la asigne.
- La restricción final es `state <> 'ACTIVE' OR organization_id IS NOT NULL`.
- Una llamada solo usa una activación si la organización de la key es la del curso (`CourseOrganizationRegistry`).

## Usos de key contra funciones

La política es por función (`ModelFunction`) y la key del docente va por uso (`PersonalKeyUse`). Esta tabla es la regla que traduce una llamada a la política que manda y a la activación que se busca. Cierra los huecos de GENERATOR, AGENT, abiertas y EMBEDDING, que no tenían regla propia.

| Llamada | Política que manda | Activación que se busca | Particularidad |
|---|---|---|---|
| GENERATOR | GENERATOR | la del docente que pide | Una por docente, no por curso: no hay reemplazo ni aviso al dueño. En TEACHER_KEY_ONLY cada docente necesita la suya |
| TUTOR, MODERATOR, AUTHORING, PRACTICAL_GRADER | la propia | la del curso | — |
| AGENT | la propia (desde V276 y el contrato 4.95.0; antes mandaba la del TUTOR) | la de AGENT del curso | Es una key aparte de la del tutor. Sin modelo asignado, o con la fila deshabilitada, el agente queda apagado: nunca usa los modelos del TUTOR |
| CODE_AGENT (niveles ASSISTED y AGENT del asistente) | la propia | la de CODE_AGENT del curso | En TEACHER_KEY_ONLY el orden es: key del alumno (si la política de keys de alumnos del curso la admite), key del docente, organización solo con respaldo. Con STUDENT_ONLY y sin key del alumno que sirva, 424 sin pasar al docente. Un fallo del proveedor a mitad de un paso no se reintenta con otra key: el turno siguiente elige de nuevo (registro 2026-11-17) |
| OPEN_ANSWER_GRADER sin modelo propio (sale con EVALUATOR) | OPEN_ANSWER_GRADER | la de EVALUATOR del curso | Mismo modelo calibrado |
| EVALUATOR | EVALUATOR | la de EVALUATOR del curso | Mismo modelo calibrado |
| EMBEDDING, desde cualquier dominio | EMBEDDING | la de EMBEDDING del curso | Se resuelve por función y curso, no por dominio. La ingesta y el reindexado usan el curso del documento |

## Decisiones tomadas por delegación

Estas decisiones se tomaron el 2026-11-09 por delegación del usuario, con la condición de respetar sus decisiones 1 a 16 y cambiar solo lo que bloqueaba la implementación.

- **Default sin fila de política:** ORGANIZATION con fallback activado, salvo GENERATOR. Es el comportamiento actual.
- **Key USER con activaciones en dos organizaciones:** queda en la de la activación más reciente.
- **Tope por alumno sin definir en la activación:** sigue la regla actual.
- **Destinatarios de los avisos:** tpi-llm no conoce la lista de docentes de un curso. Los avisos van a los dueños de las activaciones (incluidas las desactivadas) y al ADMIN que pidió el cambio; el resto de los docentes ve el cambio en el panel del curso.
- **Agente de código en TEACHER_KEY_ONLY (2026-11-17):** la admisión del paso no conoce la key, así que un rechazo por TEACHER_KEY_ONLY del agente de código se vuelve a evaluar como key del docente; OFF y el moderador siguen cortando en la admisión. Ver docs/registro/2026-11-17-agente-de-codigo-teacher-key-only-fuentes.md.

## Enmiendas a ADR-029

ADR-029 queda vigente salvo en los puntos siguientes. Cada enmienda dice qué cambia.

- **S3, "sin interruptores por función":** deja de valer. La política por función (modo y fallback) es el único interruptor de la organización. Apagar una función ya no exige un despliegue ni un revert.
- **§4, intento con la key y caída al sistema:** la regla de no reintentar un timeout con la key de la plataforma no cambia (`mustPropagate` sigue igual). Cambia quién decide la caída: ya no es fija. El fallback a la organización es una opción del admin por función, con tope, y también aplica en TEACHER_KEY_ONLY. El generador de teóricos mantiene "error explicado, sin caer a la plataforma" como default, porque su fallback arranca desactivado.
- **§8, blindaje de la calibración:** el blindaje de la calibración institucional (corre bajo `PLATFORM`) no cambia. Cambia el rechazo de keys con dueño: la calibración del docente para EVALUATOR se admite solo para la corrida con `funding: TEACHER_KEY`, y la activación del modelo calibrado queda por curso y no por plataforma. Qué guardarraíl de `CalibratedEvaluatorPromotion` cambia exactamente: A precisar en la implementación.
- **§9 y D1, evaluadores con el mismo modelo:** la regla de "mismo `provider:model`" se mantiene para EVALUATOR y para EMBEDDING. Cambia la excepción de D1: la caída del evaluador a la credencial de la plataforma deja de ser una regla fija y pasa a ser la opción de fallback de la función, con tope. El texto "No se generaliza a otras funciones" queda sin efecto. Si `EVALUATOR_FALLBACK_FORBIDDEN` se elimina o se conserva con otro significado: A precisar en la implementación.
- **§2, key propia del agente y embeddings fuera de la key personal:** ADR-029 dice que "la key personal solo responde chat" y que los embeddings siguen con la plataforma. Este plan agrega el uso EMBEDDING (decisión 5): la key del docente puede responder embeddings, con índice atado al modelo y 768 dimensiones. Esto es un cambio de alcance y no solo de configuración.
- **§1, usos de la key personal:** `PersonalKeyUse.of` resolvía por (dominio, función). Con EMBEDDING, la resolución de ese uso pasa a ser por función y curso, porque se llama desde varios dominios.
- **§5, topes por alumno:** el tope por alumno sigue siendo el de ADR-029 cuando no hay `student_cap_usd`. Cuando lo hay, manda el de la activación, por período, y se suma un tope de fallback.
- **Fuera de alcance de ADR-029:** ADR-029 excluye "Chat del material y RAG, embeddings". Con el uso EMBEDDING esa exclusión queda parcialmente sin efecto para los embeddings. Si el chat del material y el RAG siguen fuera del alcance: A precisar en la implementación.

## Fuera de alcance

- Créditos comprados en Mercado.
- Avisos fuera de in-app (correo, Telegram y similares).

## Enmienda del 2026-11-13 (excepciones por curso)

El alcance incorpora excepciones por curso porque el ADMIN necesita poder elegir en qué cursos rige una política de función distinta de la regla general de su organización. La regla de la organización sigue siendo el default; cada excepción reemplaza la política completa para esa función y ese curso, sin herencia campo por campo. AGENT hereda el modo efectivo de TUTOR en el curso, y TUTOR y AGENT dependen del MODERATOR efectivo de ese mismo curso.

Solo el ADMIN crea, cambia y quita excepciones en esta fase. Quitar una excepción es un cambio de modo hacia la política de la organización, con motivo, vigencia y aviso según las reglas existentes; se conserva la fila inactiva. Una baja programada mantiene activa la excepción hasta su fecha efectiva (`pending_removal=true`), y un PUT que la modifique cancela esa baja (propuesto). Los conflictos de versión usan `CONFLICT` (409). La organización del curso se toma de `llm.course_organizations`; si no hay fila se usa la organización por defecto. Si no coincide con la organización del request, se responde `LLM_COURSE_COHORT_NOT_FOUND` (404); tpi-llm no consulta tpi-courses para comprobar existencia y acepta el curso cuando la regla de organización coincide. GET y DELETE responden el mismo 404 si no hay excepción activa; history conserva el historial después de la baja y responde 404 solo si no existe fila ni historial. Para una excepción MODERATOR se confirma el impacto sobre TUTOR y AGENT del curso con la misma validación del PUT organizacional. La política organizacional no modifica ni incluye en impacto o avisos a los cursos con excepción activa. La API, las validaciones, el aislamiento del curso por organización, el conteo `course_exceptions` y el historial propuesto quedan detallados en la [adenda de contrato](../../../contracts/adendas/modos-por-funcion.md#18-excepciones-por-curso). La forma propuesta para consultar historial es `/function-policies/{function}/courses/{courseId}/history`.

Las mismas excepciones pueden aplicarse o quitarse en lote de 1 a 200 cursos con atomicidad, versiones por curso, motivo común e historial por curso; el cálculo de impacto admite el mismo conjunto y devuelve totales y desglose por curso.

## Consecuencias

- Cada organización configura sus funciones sin despliegue. Los cambios a TEACHER_KEY_ONLY u OFF tienen vigencia con aviso previo.
- El moderador en fail closed deja cursos enteros sin tutor. El diálogo de impacto tiene que mostrar cuántos.
- El reindexado de embeddings cobra al docente. Hay que mostrarle una estimación antes de activar. Cómo se calcula la estimación: A precisar en la implementación.
- Mientras dura un reindexado, la búsqueda vectorial no encuentra los fragmentos del modelo anterior y el RAG responde con búsqueda léxica. Cuando la key del docente se desactiva, el índice vuelve al modelo de la organización y ese reindexado lo paga la organización.
- La baja lógica cambia los índices únicos de las activaciones. Una consulta que no filtre `enabled` devolvería activaciones viejas.
- La resolución es una única puerta de entrada (`FunctionAvailabilityResolver`). La fase 1b prohíbe leer `enabled()` fuera de `policy` con una regla ArchUnit.
- Los códigos de error nuevos llegan al front antes de su despliegue: el front tiene que mapearlos antes de la fase 2 de tpi-llm.
- Los prácticos retenidos dependen de tpi-practical-challenge: si no se despliega antes que tpi-llm 4a, los trabajos en espera van a revisión a los 30 minutos.
