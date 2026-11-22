# Prompt detallado y golden set asistido del evaluador del tutor

Fecha: 2026-10-22. Siempre disponible: el interruptor `llm.evaluation.detailed-prompt.enabled` se retiró
(2026-11-16) porque producción ya corría encendida. Registro de la decisión:
[`2026-10-22-g03-evaluador-tutor-prompt-golden-set`](../../registro/2026-10-22-g03-evaluador-tutor-prompt-golden-set.md).

## Flujo del docente

1. **Rúbrica 1..N.** Cada dimensión tiene clave, nombre, peso, qué evalúa y anclas bajo, medio y alto, con
   nota de referencia y ejemplo opcional. Los pesos son mayores que 0 y suman 100, igual que en
   `RubricValidator.validateModularRubric`. El peso 0 sigue rechazado.
2. **Prompt detallado.** El docente escribe qué evaluar y pide
   `POST /courses/{courseId}/evaluation-prompt-drafts`. Recibe `202` con un id y consulta
   `GET .../evaluation-prompt-drafts/{id}` hasta que el estado sea `COMPLETED`. El resultado trae
   `detailed_prompt`, `warnings` (`AMBIGUITY`, `ASSUMPTION`, `WEIGHT_INCONSISTENCY` u `OTHER`),
   `generator_version` y `model_id`.
3. **Golden set asistido.** Con el enunciado y la misma rúbrica, `POST /courses/{courseId}/synthetic-golden-set-cases`
   (con `dimensions`) devuelve `202`, y `GET .../synthetic-golden-set-cases/{id}` devuelve hasta 5
   conversaciones. Las conversaciones rotan las anclas baja, media y alta. Cada una trae `suggestion` con
   `reference_scores` y `score_justifications`. La conversación y la evidencia por dimensión
   (`score_justifications`) las escribe el generador; las notas (`reference_scores`) las pone el evaluador
   del curso con el mismo contrato que la calibración (`generator_version` `golden-case-v3`), para que lo
   sugerido sea lo que el modelo puntuaría. Sin `dimensions`, la misma ruta sigue devolviendo las
   plantillas de siempre.

   **Casos que muestran la nota pedida (`golden-case-v5`).** La referencia de cada caso sigue siendo el
   vector objetivo (procedencia `TARGET`). La medición con el arnés (`harness.golden=generated`,
   deepseek-v4.1-flash) mostró que con la plantilla v4 el evaluador puntuaba los casos generados +6,0 sobre
   el objetivo (+9,4 en objetivos menores a 40): al generador le costaba escribir alumnos tan flojos como se
   le pedía. Se corrige en el generador, con dos medidas:

   - La plantilla `golden-case-system-v5.txt` pide que cada dimensión se vea en un turno concreto según la
     conducta del ancla del nivel (en uno bajo, errores visibles que el alumno no corrige solo, sin razonar
     ni mencionar casos borde, dependiente del tutor, sin «mejorar» hacia el final).
   - El ensayo del evaluador, que se calcula por caso, **filtra**: si se aleja del objetivo más que la
     tolerancia del veredicto D (nota final del caso mayor que `llm.calibration.verdict.max-case-final-error`
     o alguna dimensión mayor que `max-dimension-error`), el caso se regenera con el mismo objetivo y una nota
     que dice en qué dimensiones quedó por encima o por debajo y por cuánto. Se reintenta hasta
     `llm.golden-set-proposal.max-regenerations` veces (default 2, rango 0 a 5; 0 apaga el filtro) y se
     conserva el intento de menor desvío. Cada regeneración es una llamada más al generador, por el AI
     Gateway, y entra en su presupuesto (como máximo `casos × (1 + max-regenerations)` llamadas de
     generación, más un ensayo por cada una).

   Dos propiedades más afinan el filtro (valen también para los casos del copiloto). Desde la medición del
   2026-11-18 sus defaults son 3 ensayos y `LEVELS`: la plantilla **v6 (`golden-case-v6`) es la vigente** y la
   v5 queda para `EXACT` (ver el runbook del arnés, «Resultado de casos generados con mediana y objetivo por
   nivel»):

   - `llm.golden-set-proposal.rehearsal-repetitions` (1 a 5, default 3, `LLM_GOLDEN_SET_PROPOSAL_REHEARSAL_REPETITIONS`; con 1 el ensayo es el de v5):
     el ensayo de cada caso se hace N veces en paralelo y el desvío se mide con la mediana por dimensión;
     `rehearsal_scores` guarda esa mediana. Una repetición caída no invalida las otras; con menos de la mitad
     válida el ensayo falla como siempre.
   - `llm.golden-set-proposal.target-mode` (`EXACT` o `LEVELS`, default `LEVELS`, `LLM_GOLDEN_SET_PROPOSAL_TARGET_MODE`):
     con `LEVELS` (vigente) cada dimensión recibe un nivel (bajo, medio o alto), el objetivo guardado es la nota del
     ancla (25, 60 o 90) y la plantilla `golden-case-system-v6.txt` (`golden-case-v6`) le muestra al generador
     la conducta y el ejemplo de ese nivel en lugar de un número. Con `EXACT` se vuelve a la plantilla v5
     (`golden-case-system-v5.txt`, `golden-case-v5`) y un puntaje exacto por dimensión.

   El resultado guarda por caso `generation` (opcional): `attempts` (intentos que llevó) y
   `outsideTolerance` (si el elegido quedó fuera de tolerancia). Es informativo; los campos existentes no
   cambian.

   **Por qué el ensayo es filtro y no referencia.** Si el ensayo fuera la referencia, el evaluador se
   calibraría contra sí mismo: el veredicto daría ~0 de error por construcción y no mediría nada. Es el
   problema de circularidad (C2). Como filtro solo decide qué conversación se queda; la nota que el docente
   ve y confirma sigue saliendo del objetivo.
4. **Aprobar o editar.** El docente carga los casos que quiere con el flujo de siempre
   (`POST /courses/{courseId}/golden-sets/{versionId}/cases`), confirmando o corrigiendo las notas. Después
   aprueba el prompt en la versión de rúbrica en borrador con
   `PUT /courses/{courseId}/rubrics/{versionId}/detailed-prompt`. Si manda `source_draft_id` y el texto
   coincide exactamente con el del borrador, el origen queda `GENERATED`; en cualquier otro caso, `EDITED`.
5. **Uso.** Al publicarse la versión, el prompt aprobado queda congelado con ella (trigger
   `rubric_version_v2_immutable`). La calibración lo usa como `INSTRUCCIONES DOCENTE`. Si no hay prompt
   aprobado, usa el `user_prompt` crudo. La evaluación real de intentos suma la misma sección con el prompt
   aprobado de la versión que aplica. Sin prompt aprobado, su prompt no cambia: no usa el `user_prompt`
   ([registro](../../registro/2026-10-22-g03-evaluador-usa-prompt-detallado.md)).

## Reglas

- **El modelo solo propone.** Nada entra al golden set oficial ni se activa sin que el docente lo haga con el
  flujo existente. Ese flujo vuelve a validar y anonimizar.
- **Asíncrono por el límite del Gateway.** El API Gateway corta las llamadas a los 3 s, así que los dos
  pedidos se guardan en `evaluator_authoring_jobs` (V171) y los corre un worker con `SKIP LOCKED`. La
  entrada se borra al cerrar el trabajo y la fila se purga a los 7 días.
- **Modelo y gasto.** El modelo es el de la función `GENERATOR` (el del curso si tiene uno, si no el global)
  y pasa por el AI Gateway con la atribución del curso. Un curso sin IA se rechaza al pedir (`409`). Si el
  curso se queda sin IA o sin presupuesto mientras el trabajo corre, el trabajo falla con `AI_DISABLED` o
  `BUDGET_EXHAUSTED`.
- **Separación de instrucciones y datos.** La plantilla de sistema es fija
  (`prompts/evaluator-authoring/*-v1.txt`). El texto del docente viaja delimitado como dato. No se loguean
  prompts.
- **La salida no se repara.** Si no cumple la forma pedida (JSON, claves exactas de la rúbrica, notas
  enteras de 0 a 100), el trabajo se reintenta hasta 3 veces y después falla con `INVALID_MODEL_OUTPUT`.

## Ensayo del copiloto con el equipo (decisión 15)

El ensayo de un caso del copiloto (`cases:rehearse` y la etapa REHEARSAL) no usa un evaluador suelto:
corre el mismo equipo que la calibración del curso (`ProposedCaseTeamScorer`, sobre `CalibrationTeamCases`).

- **Quién ve qué.** A (modelo de calibración del curso, regla de repeticiones de `llm.calibration`),
  B (`EVALUATOR_B`) y el árbitro (`EVALUATOR_ARBITER`) reciben el mismo prompt `team-1.0`: la rúbrica del
  borrador, el prompt del docente, las skills que evaluaría la entrega (catálogo: última versión AVAILABLE;
  en línea: markdown sanitizado; INHERIT: las que rigen; SKIP: ninguna) y las reglas vigentes del docente.
  El perfil se compila con `EffectiveProfileCompiler.preview`, sin guardar nada.
- **Regla.** Si A y B coinciden de nivel en un criterio, vale A. Si no, decide el árbitro: elige el lado del
  evaluador principal o del segundo citando una regla, o declara duda. El árbitro no pone nota propia.
- **El puntaje va dentro del nivel (2026-11-19).** El prompt `team-1.0` trae, por dimensión con tres anclas, los
  rangos de puntaje de cada nivel (`ScoreBands`): el borde entre dos niveles contiguos es el punto medio entre
  las notas de referencia (con 20/60/90: bajo 0-40, medio 41-75, alto 76-100) y la nota de referencia es el
  centro típico, no un valor fijo. Antes el modelo veía solo las notas de referencia y devolvía siempre 20/60/90.
  El parser lleva el puntaje al borde más cercano del rango de su nivel si lo excede (el nivel y la cita no se
  tocan), en vez de descartar la respuesta. Dimensiones sin tres anclas con nota de referencia crecientes no
  llevan rangos ni corrección. El modo `levels` del veredicto no cambia: es solo la forma de juzgar la corrida.
- **Sin equipo completo** (falta B o el árbitro) el ensayo corre con A solo y no guarda `team_rehearsal`.
- **Qué se guarda.** `case_status[i].team_rehearsal` con `has_differences` y, por criterio, `outcome`
  (AGREED, ARBITER_RESOLVED, DOUBT), `primary`, `secondary`, `chosen`, `rule` y `final`. `rehearsal_scores`
  pasa a ser el `final` por criterio, sin los criterios en duda. La entrega lleva el detalle a
  `golden_set_cases.rehearsal_team` (V323; V315 antes de la integración con develop del 2026-11-21) y la lectura del caso lo devuelve como `rehearsal_team`.

**Llamadas al proveedor por caso, en el peor caso:** A hasta 5 (regla escalonada por defecto: 2 a 5; con la
regla fija, `llm.calibration.repetitions`), B hasta 2 (la segunda reintenta un formato inválido) y el árbitro 1
(solo si hay desacuerdo de nivel con reglas para citar): **8**. Sin desacuerdo son 2 a 3 llamadas (A mínimo 2,
B 1). Antes del cambio eran 1 por caso (3 con `rehearsal-repetitions`). Los reintentos de infraestructura
del proveedor (429, timeouts) no se cuentan.

**Presupuesto.** Cada turno de ensayo reserva en el gateway, antes de la primera llamada, la cuota del
evaluador para `casos × 8` llamadas (4.000 tokens y USD 0,01 por llamada, lease de 90 s por llamada más 60 s,
como la calibración) y la liquida con lo que gastó. Si la cuota no alcanza el turno falla con
`COPILOT_QUOTA_EXCEEDED` sin llamar al proveedor. El lease del trabajo
(`AuthoringJobRunner.leaseFor`: 108 llamadas de, como mínimo, 60 s más el timeout del generador, o sea más de
108 min) cubre el peor tiempo de un turno de 12 casos: por caso, A en dos tandas y después el árbitro (B corre
en paralelo con A), tres esperas seguidas de 90 s como máximo, unos 54 min en total.

## Pendiente

- **UI del docente.** Va en el repositorio del frontend, en otra rama.
- **Modelo distinto para generar y para juzgar.** Hoy el asistente usa `GENERATOR` y la calibración usa
  `EVALUATOR`. Conviene asignarles modelos de familias distintas para no inflar la coincidencia.
- **Peso 0 para dimensiones informativas.** Queda a decisión de Lucas.
