import { PipelineStep, RelatedRead, ScenarioDefinition, StatusRow } from '../models/evaluador.models';
import { COURSE } from './attempt-closed';

/** Pasos del evaluador, de la entrada del evento a la publicación. */
export const PIPELINE: PipelineStep[] = [
  {
    id: 'entrada',
    title: 'Tema 05 publica ATTEMPT_CLOSED',
    tags: [{ tone: 'neutral', text: 'Kafka' }],
    description:
      'Evento con envelope {eventId, eventType, eventVersion 1, timestamp, producer, payload} y los headers traceparent y X-Request-Id. El payload trae attemptId, courseCohortId, learnerId y la transcripción completa.',
    reference: 'docs/contracts/llm-service.asyncapi.yaml · topic llm.events',
  },
  {
    id: 'validacion',
    title: 'Validación y deduplicación',
    tags: [{ tone: 'gold', text: 'seguridad' }, { tone: 'red', text: 'puede cortar' }],
    description:
      'El listener ignora otros eventType y manda a dead-letter lo mal formado (sin attemptId, attemptId que no es UUID, transcripción que no es lista, sin eventVersion, sin traceparent W3C, sin X-Request-Id, producer o timestamp fuera de formato). Un eventId ya procesado se descarta.',
    reference: 'messaging/kafka/consumer/PracticeAttemptClosedListener · DeadLetterPublisher · KafkaConsumedEventsRepository',
  },
  {
    id: 'evidencia',
    title: 'Evidencia evaluable',
    tags: [{ tone: 'neutral', text: 'sin llamar al modelo' }, { tone: 'red', text: 'puede cortar' }],
    description:
      'Si la transcripción llega vacía, o solo trae preguntas que quedaron sin ayuda (outcome unavailable), no hay nada que evaluar: no se llama al modelo y se publica SCORE_NOT_EVALUATED, sin nota y una sola vez por intento. Las preguntas sin ayuda no se le muestran al modelo ni se penalizan.',
    reference: 'application/service/AttemptEvaluationService · EvaluableTranscript',
  },
  {
    id: 'rubrica',
    title: 'Rúbrica vigente',
    tags: [{ tone: 'neutral', text: '5 dimensiones' }],
    description:
      'Se lee la rúbrica con sus pesos y criterios por dimensión (autonomía, claridad, progresión, cumplimiento, eficiencia). Hoy sale de la configuración del servicio, no de la rúbrica activa del curso-cohorte.',
    reference: 'application/service/AttemptEvaluationService · RubricVersionRepository',
  },
  {
    id: 'modelo',
    title: 'Evaluación con el modelo (AI Gateway)',
    tags: [{ tone: 'gold', text: 'seguridad' }, { tone: 'red', text: 'puede diferir' }],
    description:
      'Se invoca la función EVALUATOR por el AI Gateway con un timeout. Si el modelo no responde o responde algo que no es el JSON esperado, no hay puntaje: se publica SCORE_DEFERRED con el motivo y un retryFrom.',
    reference: 'application/service/AttemptEvaluationService · EvaluatorPrompt · ModelInvocationService',
  },
  {
    id: 'puntaje',
    title: 'Puntaje total',
    tags: [{ tone: 'neutral', text: 'determinístico' }],
    description:
      'El modelo devuelve las 5 dimensiones 0-100; el total lo calcula el código con los pesos de la rúbrica (deben sumar 100) y redondeo HALF_UP. El modelo no calcula el total.',
    reference: 'domain/evaluation/AttemptScore',
  },
  {
    id: 'salida',
    title: 'Publicación por outbox',
    tags: [{ tone: 'neutral', text: 'Kafka' }],
    description:
      'SCORE_CALCULATED (o SCORE_DEFERRED o SCORE_NOT_EVALUATED) sale por la tabla outbox hacia llm.events, con key = attemptId, el mismo X-Request-Id y un traceparent hijo del recibido.',
    reference: 'messaging/kafka/KafkaEventProducer · EventOutboxRelay',
  },
];

/** Escenarios de la demo en vivo; la lógica de cada uno está en ScenarioRunnerService. */
export const SCENARIOS: ScenarioDefinition[] = [
  {
    id: 'valido',
    group: 'Funcional',
    title: 'Cierre válido → SCORE_CALCULATED',
    description:
      'Tema 05 publica el cierre de un intento con su transcripción. El evaluador puntúa las cinco dimensiones y publica el resultado con la misma correlación.',
    expected: 'SCORE_CALCULATED con 5 dimensiones 0-100, total, key = attemptId y trazabilidad',
    step: 'salida',
  },
  {
    id: 'duplicado',
    group: 'Idempotencia',
    title: 'Mismo eventId repetido → no se duplica',
    description:
      'Se vuelve a publicar exactamente el mismo evento (mismo eventId), como en un reintento de Kafka, y detrás un intento testigo. Cuando el testigo ya fue evaluado, no debe haber aparecido otro puntaje del intento original.',
    expected: 'La cantidad de SCORE_CALCULATED del intento no cambia',
    step: 'validacion',
  },
  {
    id: 'mismo-intento',
    group: 'Idempotencia',
    title: 'Mismo intento, eventId nuevo → no se duplica',
    description:
      'Se publica el cierre del mismo intento con un eventId distinto, y detrás un intento testigo. Hay una sola evaluación por intento: cuando el testigo ya fue evaluado, no debe haber otro puntaje del intento original.',
    expected: 'La cantidad de SCORE_CALCULATED del intento no cambia',
    step: 'validacion',
  },
  {
    id: 'invalidos',
    group: 'Validación',
    title: 'Eventos inválidos → sin puntaje',
    description:
      'Se publican siete eventos que el listener debe rechazar o ignorar: sin attemptId, attemptId que no es UUID, transcripción que no es lista, sin traceparent, sin X-Request-Id, sin eventVersion y otro eventType.',
    expected:
      'Ningún SCORE_* para esa cohorte, con el evaluador ya al día (su paso por dead-letter no se comprueba acá)',
    step: 'validacion',
  },
  {
    id: 'caido',
    group: 'Resiliencia',
    title: 'Evaluador caído → SCORE_DEFERRED',
    description:
      'Se asigna por un momento al evaluador el modelo fake “fake-evaluator-invalid” (responde texto que no es JSON), se cierra un intento y se restaura la asignación original. Cambia datos de la base local.',
    expected: 'SCORE_DEFERRED con motivo INVALID_MODEL_RESPONSE y retryFrom · asignación restaurada',
    step: 'modelo',
    mutates: true,
  },
  {
    id: 'chat-vacio',
    group: 'Sin evidencia',
    title: 'Chat vacío → SCORE_NOT_EVALUATED',
    description:
      'El alumno entregó sin usar el tutor y la transcripción llega vacía. No hay nada que evaluar: el evaluador no llama al modelo y publica SCORE_NOT_EVALUATED con motivo NO_CHAT, sin nota.',
    expected: 'SCORE_NOT_EVALUATED con reason NO_CHAT, sin score ni dimensions y ningún SCORE_CALCULATED',
    step: 'evidencia',
  },
  {
    id: 'sin-ayuda',
    group: 'Sin evidencia',
    title: 'Solo preguntas sin ayuda → SCORE_NOT_EVALUATED',
    description:
      'El tutor no estuvo disponible y todas las preguntas del alumno quedaron sin respuesta (outcome unavailable). Una falla del servicio no es una conducta del alumno: no hay evidencia, no se llama al modelo y no hay nota.',
    expected: 'SCORE_NOT_EVALUATED con reason NO_USABLE_TUTOR_RESPONSE y ningún SCORE_CALCULATED',
    step: 'evidencia',
  },
  {
    id: 'chat-mixto',
    group: 'Sin evidencia',
    title: 'Chat con una pregunta sin ayuda → se evalúa lo utilizable',
    description:
      'El alumno tuvo un intercambio real y una pregunta que quedó sin ayuda. Se evalúa lo utilizable: la pregunta sin ayuda no se le muestra al modelo ni se penaliza.',
    expected: 'SCORE_CALCULATED y ningún SCORE_NOT_EVALUATED',
    step: 'evidencia',
  },
];

/** Lecturas de solo consulta con identidad de admin delegando al docente de la demo. */
export const RELATED_READS: RelatedRead[] = [
  {
    id: 'asignacion',
    title: 'Modelo asignado al evaluador',
    path: '/api/llm/model-assignments/evaluator',
    why: 'Qué deployment ejecuta la función EVALUATOR.',
  },
  {
    id: 'rubricas',
    title: 'Rúbricas del curso',
    path: `/api/llm/courses/${COURSE}/rubrics`,
    why: 'Versiones de la rúbrica del curso (hoy el evaluador no las usa: toma una fija por configuración).',
  },
  {
    id: 'plantillas',
    title: 'Plantillas de rúbrica',
    path: '/api/llm/rubric-templates',
    why: 'Catálogo institucional del que sale la rúbrica por defecto.',
  },
  {
    id: 'calibracion',
    title: 'Calibración activa del curso',
    path: `/api/llm/courses/${COURSE}/active-calibration`,
    why: 'Calibración vigente con golden set; sin ella el evaluador no debería dar puntajes válidos.',
  },
  {
    id: 'corridas',
    title: 'Corridas de calibración',
    path: `/api/llm/courses/${COURSE}/calibrations`,
    why: 'Historial de corridas del curso.',
  },
  {
    id: 'pendientes',
    title: 'Evaluaciones pendientes por calibración',
    path: `/api/llm/courses/${COURSE}/pending-evaluations`,
    why: 'Cola de EP-04 (intentos que esperan una calibración). No son los SCORE_DEFERRED del evaluador.',
  },
  {
    id: 'uso',
    title: 'Consumo de IA del evaluador',
    path: '/api/llm/admin/consumption/domains/evaluator',
    why: 'Llamadas, latencia y modelos del dominio evaluator en el mes. Reemplaza a /admin/gateway/usage, que no existe.',
  },
];

/** Qué está implementado y verificado con esta demo, qué está a medias y qué falta. */
export const STATUS_ROWS: StatusRow[] = [
  { state: 'anda', feature: 'Consumir ATTEMPT_CLOSED con validación de envelope y headers', detail: 'Envelope, eventVersion 1, producer y timestamp con formato, traceparent W3C y X-Request-Id obligatorios. Lo inválido va a dead-letter y no produce puntaje.', where: 'PracticeAttemptClosedListener · escenarios 1 y 4' },
  { state: 'anda', feature: 'No procesar dos veces el mismo evento', detail: 'El mismo eventId se ignora.', where: 'KafkaConsumedEventsRepository · escenario 2' },
  { state: 'anda', feature: 'Puntaje en 5 dimensiones con total ponderado por el código', detail: 'El modelo evalúa las dimensiones; el total sale de los pesos de la rúbrica.', where: 'AttemptScore · escenario 1' },
  { state: 'anda', feature: 'Publicar SCORE_CALCULATED con correlación', detail: 'key = attemptId, mismo X-Request-Id, traceparent hijo, evaluador (proveedor y modelo).', where: 'KafkaEventProducer · escenario 1' },
  { state: 'anda', feature: 'Degradar a SCORE_DEFERRED cuando el modelo falla', detail: 'Modelo caído o respuesta que no es el JSON esperado: no se pierde el intento, se avisa con el motivo.', where: 'AttemptEvaluationService · escenario 5' },
  { state: 'anda', feature: 'Una evaluación por intento', detail: 'Un segundo ATTEMPT_CLOSED del mismo intento con otro eventId no genera otro puntaje (escenario 3): la tabla de evaluaciones es append-only y única por intento.', where: 'PublishedEvaluationRepository · escenario 3' },
  { state: 'anda', feature: 'Intento sin evidencia: SCORE_NOT_EVALUATED', detail: 'Chat vacío o solo preguntas sin ayuda (outcome unavailable): no se llama al modelo ni se da nota; sale una sola vez por intento. Las preguntas sin ayuda no se penalizan.', where: 'AttemptEvaluationService · EvaluableTranscript · escenarios 6 a 8' },
  { state: 'parcial', feature: 'Rúbrica del intento', detail: 'Se usa una rúbrica fija por configuración (llm.evaluation.rubric-version-id), no la activa del curso-cohorte.', where: 'AttemptEvaluationService' },
  { state: 'parcial', feature: 'Dead-letter', detail: 'Se guarda en la tabla llm.event_dead_letter; no se publica en un tópico .DLT ni hay endpoint para verla, por eso esta demo no puede mostrarla.', where: 'DeadLetterPublisher' },
  { state: 'anda', feature: 'Reintento de los diferidos', detail: 'SCORE_DEFERRED se publica con retryFrom y un worker propio reintenta con espera creciente. Al agotar los reintentos publica SCORE_DEFERRED_RETRY_EXHAUSTED.', where: 'DeferredEvaluationRetryWorker' },
  { state: 'anda', feature: 'Guardar el puntaje y consultarlo', detail: 'La evaluación se guarda sin poder editarse. El alumno la consulta por intento y el docente tiene listado y detalle por curso.', where: 'PublishedEvaluationRepository · lectura del alumno y del docente' },
  { state: 'anda', feature: 'Justificación y confianza por dimensión', detail: 'El evento trae una justificación breve por dimensión; la confianza se guarda y la ve el docente, no el alumno.', where: 'ExplainedEvaluatorPrompt' },
  { state: 'anda', feature: 'Apelación del alumno y corrección docente', detail: 'El alumno apela y el docente corrige con un motivo: se agrega un registro y la evaluación original no cambia. SCORE_CORRECTED sale apagado hasta el OK de Tema 05.', where: 'evaluation_appeals · evaluation_corrections (V79, V80)' },
  { state: 'parcial', feature: 'Bloquear el cierre de un curso con puntajes pendientes', detail: 'El conteo de pendientes por curso está en una rama sin mergear, esperando el visto bueno del contrato.', where: 'US #4996' },
  { state: 'anda', feature: 'Métricas del evaluador', detail: 'Contadores por resultado y motivo, histograma del tiempo hasta el puntaje, cola diferida y costo y tokens por función.', where: 'EvaluationMetrics' },
  { state: 'parcial', feature: 'Resultado con evaluador real y límites del piloto', detail: 'Corre con el modelo fake. No se validan todavía 200 turnos, 4000 puntos de código por turno ni 512 KiB por evento.', where: 'docs/contracts/equipos/propuesta-attempt-closed-t05-t07.md' },
  { state: 'doc', feature: 'Estado de la integración con Tema 05', detail: 'Qué consume y qué rechaza el listener, con evidencia, y el acuerdo escrito con Tema 05.', where: 'docs/06-operacion-calidad-y-pruebas/04-estado-de-implementacion/ep-05' },
];
