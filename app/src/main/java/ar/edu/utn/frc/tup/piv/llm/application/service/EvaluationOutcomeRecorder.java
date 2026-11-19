package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.model.DeferredRetryAttempt;
import ar.edu.utn.frc.tup.piv.llm.application.model.DeferredRetryEntry;
import ar.edu.utn.frc.tup.piv.llm.application.model.OpenEvaluatorIncident;
import ar.edu.utn.frc.tup.piv.llm.application.model.ParkedAttempt;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.DeferredEvaluationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorIncidentPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ClosedAttempt;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.EvaluationOutcome;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ScoreCalculated;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluationReviewFlagPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ScoreDeferred;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ScoreNotEvaluated;
import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.EvaluationEngine;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaEventProducer;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;

/** Efectos de salida de una evaluación: publica `SCORE_CALCULATED`,
 * `SCORE_DEFERRED` o `SCORE_NOT_EVALUATED` y mantiene la cola diferida y los
 * incidentes de evaluador caído (US #369). Debe llamarse dentro de la
 * transacción de quien evalúa. */
@Service
public class EvaluationOutcomeRecorder {
  /** Motivo del diferimiento por un error inesperado al evaluar. */
  public static final String UNEXPECTED_ERROR = "UNEXPECTED_ERROR";
  /** Motivo interno de espera por la bolsa del curso: nunca sale en un evento. */
  public static final String COURSE_BUDGET_EXHAUSTED = "COURSE_BUDGET_EXHAUSTED";
  /** Motivo interno de espera de un intento cuyo curso Cursos no informó (el
   * nombre es histórico): nunca sale en un evento. */
  public static final String RULES_ENGINE_PENDING = "RULES_ENGINE_PENDING";
  /** Motivo interno de espera de un intento cuyo curso no tiene calibración
   * aprobada y vigente con la compuerta encendida: nunca sale en un evento. */
  public static final String CALIBRATION_GATE_WAIT = "CALIBRATION_GATE_WAIT";
  /** Tipo de evento publicado al abrirse un incidente de evaluador caído. */
  public static final String EVALUATOR_UNAVAILABLE = "EVALUATOR_UNAVAILABLE";
  /** Evento publicado cuando un intento agota sus reintentos. */
  public static final String SCORE_DEFERRED_RETRY_EXHAUSTED = "SCORE_DEFERRED_RETRY_EXHAUSTED";
  /** Evento publicado cuando se resuelve un incidente de evaluador caído. */
  public static final String EVALUATOR_RECOVERED = "EVALUATOR_RECOVERED";
  /** Logger de la constancia de saneado de transcripciones. */
  private static final Logger LOG = LoggerFactory.getLogger(EvaluationOutcomeRecorder.class);

  /** Outbox transaccional de eventos. */
  private final KafkaEventProducer events;
  /** Cola de intentos diferidos. */
  private final DeferredEvaluationPort deferred;
  /** Incidentes de evaluador caído. */
  private final EvaluatorIncidentPort incidents;
  /** Métricas Micrometer del evaluador. */
  private final EvaluationMetrics metrics;
  /** Marcas de revisión de los intentos. */
  private final EvaluationReviewFlagPort reviewFlags;
  /** Compuerta de calibración, que el reintento vuelve a consultar. */
  private final EvaluationAvailabilityService availability;
  /** Avisa a una cohorte nueva que se suma a un incidente ya abierto; es opcional. */
  private DeferredEvaluationScopeNotifier scopeNotifier;
  /** Retención de política del evaluador; sin ella nada se retiene. */
  private EvaluatorPolicyHold policyHold;
  /** Compuerta de calibración; sin ella nada espera calibración. */
  private CalibrationGate calibrationGate;
  /** Último intento revisado entre los que esperan calibración; null vuelve a
   * empezar. En memoria, como {@code rulesCursor}. */
  private final AtomicReference<UUID> calibrationCursor = new AtomicReference<>();
  /** Último curso revisado entre los que esperan al motor de reglas; null
   * vuelve a empezar. Vive en memoria: con varias réplicas cada una recorre
   * por su cuenta (repite trabajo, no se equivoca: despertar es idempotente). */
  private final AtomicReference<UUID> rulesCursor = new AtomicReference<>();

  /** @param eventsParam outbox transaccional de eventos
   * @param deferredParam cola de intentos diferidos
   * @param incidentsParam incidentes de evaluador caído
   * @param metricsParam métricas Micrometer del evaluador
   * @param reviewFlagsParam marcas de revisión de los intentos
   * @param availabilityParam compuerta de calibración de los reintentos */
  public EvaluationOutcomeRecorder(
      KafkaEventProducer eventsParam,
      DeferredEvaluationPort deferredParam,
      EvaluatorIncidentPort incidentsParam,
      EvaluationMetrics metricsParam,
      EvaluationReviewFlagPort reviewFlagsParam,
      EvaluationAvailabilityService availabilityParam) {
    this.events = eventsParam;
    this.deferred = deferredParam;
    this.incidents = incidentsParam;
    this.metrics = metricsParam;
    this.reviewFlags = reviewFlagsParam;
    this.availability = availabilityParam;
  }

  // Constructor que usa Spring: suma el aviso a una cohorte que entra a un
  // incidente abierto. Es de paquete para no exceder los parámetros públicos.
  @org.springframework.beans.factory.annotation.Autowired
  EvaluationOutcomeRecorder(
      KafkaEventProducer eventsParam,
      DeferredEvaluationPort deferredParam,
      EvaluatorIncidentPort incidentsParam,
      EvaluationMetrics metricsParam,
      EvaluationReviewFlagPort reviewFlagsParam,
      EvaluationAvailabilityService availabilityParam,
      DeferredEvaluationScopeNotifier scopeNotifierParam) {
    this(
        eventsParam,
        deferredParam,
        incidentsParam,
        metricsParam,
        reviewFlagsParam,
        availabilityParam);
    this.scopeNotifier = scopeNotifierParam;
  }

  /** @param eventsParam outbox transaccional de eventos
   * @param deferredParam cola de intentos diferidos
   * @param incidentsParam incidentes de evaluador caído
   * @param metricsParam métricas Micrometer del evaluador
   * @param scopeNotifierParam notificador de cohortes que se suman a un incidente */
  public EvaluationOutcomeRecorder(
      KafkaEventProducer eventsParam,
      DeferredEvaluationPort deferredParam,
      EvaluatorIncidentPort incidentsParam,
      EvaluationMetrics metricsParam,
      DeferredEvaluationScopeNotifier scopeNotifierParam) {
    this(eventsParam, deferredParam, incidentsParam, metricsParam, null, null);
    this.scopeNotifier = scopeNotifierParam;
  }

  /** @param policyHoldParam retención de política del evaluador */
  @org.springframework.beans.factory.annotation.Autowired(required = false)
  void setPolicyHold(EvaluatorPolicyHold policyHoldParam) {
    this.policyHold = policyHoldParam;
  }

  /** @param gateParam compuerta de calibración */
  @org.springframework.beans.factory.annotation.Autowired(required = false)
  public void setCalibrationGate(CalibrationGate gateParam) {
    this.calibrationGate = gateParam;
  }

  /** @param attemptId intento a buscar
   * @return cuándo se difirió por primera vez, poco después del cierre; vacío
   *     si nunca se difirió */
  public Optional<Instant> deferredSince(UUID attemptId) {
    return deferred.deferredSince(attemptId);
  }

  /** Actualiza las métricas de la cola con los conteos por estado.
   * @param countsByState filas activas agrupadas por estado */
  public void updateQueueCounts(Map<String, Long> countsByState) {
    metrics.updateQueueCounts(countsByState);
  }

  /** Publica el puntaje, cierra la fila diferida del intento (si la había) y
   * registra la métrica de latencia.
   * @param score evento con el puntaje calculado
   * @param start instante en que comenzó la evaluación del intento */
  public void recordScored(ScoreCalculated score, Instant start) {
    events.enqueueForCourse(
        KafkaTopics.LLM_EVENTS,
        score.attemptId().toString(),
        AttemptEvaluationService.SCORE_CALCULATED,
        score,
        score.courseCohortId());
    closeDeferredRow(score.attemptId(), true);
    metrics.recordScored(start);
  }

  /** Encola `SCORE_UNDER_REVIEW`: la nota del intento queda retenida hasta que
   * el docente la revise o venza el plazo. Cierra la fila diferida del intento,
   * si la había. Lleva el sobre estándar: key = attempt_id, headers del outbox
   * y la organización del curso.
   * @param review aviso de nota en revisión
   * @param start instante en que comenzó la evaluación del intento */
  public void recordUnderReview(AttemptEvaluationService.ScoreUnderReview review, Instant start) {
    events.enqueueForCourse(
        KafkaTopics.LLM_EVENTS,
        review.attemptId().toString(),
        AttemptEvaluationService.SCORE_UNDER_REVIEW,
        review,
        review.courseCohortId());
    closeDeferredRow(review.attemptId(), true);
    metrics.recordUnderReview(start);
  }

  /** Cierra un intento sin nota por falta de evidencia: publica
   * `SCORE_NOT_EVALUATED` y cierra su fila diferida, si la había. No anuncia
   * recuperación: el evaluador no llegó a responder.
   * @param attempt intento sin evidencia evaluable
   * @param reason motivo, {@code NO_CHAT} o {@code NO_USABLE_TUTOR_RESPONSE} */
  public void recordNotEvaluated(ClosedAttempt attempt, String reason) {
    events.enqueueForCourse(
        KafkaTopics.LLM_EVENTS,
        attempt.attemptId().toString(),
        AttemptEvaluationService.SCORE_NOT_EVALUATED,
        new ScoreNotEvaluated(
            attempt.attemptId(), attempt.courseCohortId(), attempt.learnerId(), reason),
        attempt.courseCohortId());
    closeDeferredRow(attempt.attemptId(), false);
    metrics.recordNotEvaluated(reason);
  }

  /** @param attemptId intento a consultar
   * @return si ese intento ya cerró sin nota y no hay que repetirlo */
  public boolean notEvaluatedAlreadyPublished(UUID attemptId) {
    return events.alreadyEnqueued(
        AttemptEvaluationService.SCORE_NOT_EVALUATED, attemptId.toString());
  }

  /** Revalida la calibración de un intento diferido antes de reintentarlo.
   * Si dejó de ser válida, lo encola en calibración pendiente y cierra su
   * fila diferida sin publicar otro `SCORE_DEFERRED`.
   * @param attempt intento diferido a reintentar
   * @return {@code true} si quedó esperando calibración
   * @throws CalibrationNotAssignedException si no tiene calibración asignada */
  public boolean deferToCalibration(ClosedAttempt attempt) {
    // Un reintento no trae eventId: la clave de idempotencia es el intento.
    UUID key = attempt.attemptId();
    if (!availability.queueWhenUnavailable(key, attempt.challengeId(), key)) {
      return false;
    }
    deferred.markCompleted(key).ifPresent(id -> closeIncidentIfDrained(id, false));
    return true;
  }

  /** Estaciona el intento si la bolsa de su curso se gastó. No publica
   * `SCORE_DEFERRED` (el evaluador no está caído), no abre incidente ni consume
   * reintentos: la fila queda sin próxima fecha hasta que se reponga.
   * @param attempt intento a evaluar
   * @return {@code true} si quedó esperando la bolsa */
  public boolean deferToBudget(ClosedAttempt attempt) {
    return deferToBudget(attempt, Runnable::run);
  }

  private boolean deferToBudget(ClosedAttempt attempt, Consumer<Runnable> writes) {
    if (!availability.budgetExhausted(attempt.courseCohortId())) {
      return false;
    }
    LOG.warn("Intento {} esperando: la bolsa del curso se gastó", attempt.attemptId());
    writes.accept(() -> park(attempt, COURSE_BUDGET_EXHAUSTED));
    return true;
  }

  /** Elige el motor de esta pasada sin contarlo: la métrica la suma quien
   * actúa con él. Sin compuertas (sin {@code availability}) es el modelo.
   * @param attempt intento a evaluar
   * @return {@code MODEL}, {@code NONE} (sin IA) o {@code RULES} (sin dato) */
  public EvaluationEngine engineFor(ClosedAttempt attempt) {
    EvaluationEngine engine =
        availability == null ? null : availability.engineFor(attempt.courseCohortId());
    // Sin motor informado se evalúa con el modelo, como antes de elegirlo.
    return engine == null ? EvaluationEngine.MODEL : engine;
  }

  /** Un curso sin IA no recibe respuesta del evaluador: no publica ningún
   * evento ni abre incidente. Solo cierra la fila del claim y purga su
   * transcripción (D3), para que nada la reintente.
   * @param attempt intento de un curso sin IA
   * @param writes frontera corta de persistencia
   * @return {@code SKIPPED_NO_AI} */
  EvaluationOutcome skipWithoutAi(ClosedAttempt attempt, Consumer<Runnable> writes) {
    metrics.recordEngine(CourseAiMode.NO_AI, EvaluationEngine.NONE);
    LOG.info("Intento {} sin evaluar: el curso es sin IA", attempt.attemptId());
    writes.accept(() -> closeDeferredRow(attempt.attemptId(), false));
    return EvaluationOutcome.SKIPPED_NO_AI;
  }

  private void park(ClosedAttempt attempt, String reason) {
    metrics.recordDeferred(reason);
    deferred.park(
        new DeferredRetryAttempt(
            attempt.attemptId(),
            attempt.courseCohortId(),
            attempt.learnerId(),
            attempt.challengeId(),
            attempt.transcript(),
            null),
        reason);
  }

  /** Evalúa con modelo salvo sin dato (espera) o sin bolsa; cuenta la pasada.
   * @param attempt intento
   * @param engine {@code MODEL} o {@code RULES}; sin IA, la evidencia ya cerró
   * @param evaluate invocación sin transacción
   * @param writes frontera corta de persistencia
   * @return resultado o espera institucional */
  public EvaluationOutcome unlessCourseWaits(
      ClosedAttempt attempt,
      EvaluationEngine engine,
      Supplier<EvaluationOutcome> evaluate,
      Consumer<Runnable> writes) {
    if (availability == null) {
      return evaluate.get();
    }
    metrics.recordEngine(engine.courseMode(), engine);
    if (engine == EvaluationEngine.RULES) {
      // Sin dato de Cursos: espera como la bolsa, sin SCORE_DEFERRED, sin
      // incidente ni reintentos consumidos, hasta que Cursos informe el modo.
      LOG.info("Intento {} esperando: no se pudo saber si el curso usa IA", attempt.attemptId());
      writes.accept(() -> park(attempt, RULES_ENGINE_PENDING));
      return EvaluationOutcome.RULES_PENDING;
    }
    if (deferToPolicy(attempt, writes)) {
      return EvaluationOutcome.POLICY_PENDING;
    }
    if (deferToCalibrationGate(attempt, writes)) {
      return EvaluationOutcome.CALIBRATION_PENDING;
    }
    return deferToBudget(attempt, writes) ? EvaluationOutcome.BUDGET_PENDING : evaluate.get();
  }

  // Con la compuerta encendida, un curso sin calibración aprobada y vigente
  // espera con su transcripción hasta que se calibre o venza el plazo; vencido,
  // se evalúa igual (sin calibrar) para que Motor no cierre sin nota.
  private boolean deferToCalibrationGate(ClosedAttempt attempt, Consumer<Runnable> writes) {
    if (calibrationGate == null
        || !calibrationGate.holds(attempt.challengeId(), attempt.courseCohortId())
        || calibrationGate.expired(deferred.deferredSince(attempt.attemptId()).orElse(null), Instant.now())) {
      return false;
    }
    LOG.info("Intento {} esperando: el curso no tiene calibración aprobada y vigente", attempt.attemptId());
    writes.accept(() -> park(attempt, CALIBRATION_GATE_WAIT));
    return true;
  }

  /** @param calibrated si la evaluación salió de una calibración vigente
   * @return si la nota sale "sin calibrar" tras la espera de la compuerta */
  public boolean evaluatedUncalibrated(boolean calibrated) {
    return !calibrated && calibrationGate != null && calibrationGate.enabled();
  }

  /** Despierta, de a una página por pasada, los intentos que esperaban
   * calibración y ya la tienen, o vencieron el plazo. Idempotente.
   * @param limit máximo de intentos a revisar en esta pasada
   * @param binder corre el trabajo con la organización de la fila
   * @return intentos que volvieron a la cola de reintentos */
  public int resumeCalibrationParked(int limit, BiConsumer<UUID, Runnable> binder) {
    if (calibrationGate == null) {
      return 0;
    }
    List<ParkedAttempt> page = deferred.parkedAttemptsAfter(CALIBRATION_GATE_WAIT, calibrationCursor.get(), limit);
    calibrationCursor.set(page.size() < limit ? null : page.get(page.size() - 1).attemptId());
    int[] resumed = {0};
    for (ParkedAttempt parked : page) {
      if (parked.organizationId() == null) {
        LOG.warn("El intento {} que espera calibración no tiene organización", parked.attemptId());
        continue;
      }
      binder.accept(parked.organizationId(), () -> {
        boolean ready = !calibrationGate.holds(parked.challengeId(), parked.courseCohortId())
            || calibrationGate.expired(parked.since(), Instant.now());
        if (ready && deferred.wakeParkedAttempt(parked.attemptId(), CALIBRATION_GATE_WAIT)) {
          resumed[0]++;
        }
      });
    }
    return resumed[0];
  }

  // La política de la organización corta el evaluador (OFF, o TEACHER_KEY_ONLY
  // sin key usable): el intento espera con su causa y su plazo, sin publicar
  // SCORE_DEFERRED, sin abrir un incidente del evaluador y sin gastar reintentos.
  private boolean deferToPolicy(ClosedAttempt attempt, Consumer<Runnable> writes) {
    var hold = policyHold == null ? Optional.<EvaluatorPolicyHold.Hold>empty()
        : policyHold.holdFor(attempt.courseCohortId(), attempt.learnerId());
    if (hold.isEmpty()) {
      return false;
    }
    LOG.warn("Intento {} retenido por la política [causa={}]", attempt.attemptId(), hold.get().cause());
    metrics.recordDeferred(hold.get().cause());
    writes.accept(() -> policyHold.park(
        new DeferredRetryAttempt(attempt.attemptId(), attempt.courseCohortId(), attempt.learnerId(),
            attempt.challengeId(), attempt.transcript(), null),
        hold.get()));
    return true;
  }

  /** Devuelve a la cola, en orden de llegada, los intentos estacionados de los
   * cursos cuya bolsa ya tiene saldo (porque se repuso o se apagó el corte).
   * @param limit máximo de cursos a revisar en esta pasada
   * @return intentos que volvieron a la cola de reintentos */
  public int resumeBudgetParked(int limit) {
    int resumed = 0;
    for (UUID course : deferred.parkedCohorts(COURSE_BUDGET_EXHAUSTED, limit)) {
      if (!availability.budgetExhausted(course)) {
        resumed += deferred.wakeParked(course, COURSE_BUDGET_EXHAUSTED);
      }
    }
    return resumed;
  }

  /** Resuelve lo estacionado sin dato de Cursos: con IA vuelve a la cola; sin
   * IA sostenida el tiempo mínimo se cierra y purga (D3) sin publicar; sin dato
   * sigue esperando. Cada pasada sigue desde el último curso revisado.
   * @param limit máximo de cursos a revisar en esta pasada
   * @return intentos que volvieron a la cola de reintentos */
  public int resumeRulesParked(int limit) {
    List<UUID> page =
        deferred.parkedCohortsAfter(RULES_ENGINE_PENDING, rulesCursor.get(), limit);
    rulesCursor.set(page.size() < limit ? null : page.get(page.size() - 1));
    int resumed = 0;
    for (UUID course : page) {
      CourseAiMode mode = availability.parkedCourseMode(course);
      // Una lectura sin IA (un dato mal cargado, un cambio pasajero) no alcanza
      // para purgar: tiene que sostenerse el tiempo mínimo configurado.
      if (availability.confirmedWithoutAi(course, mode)) {
        closeWithoutAi(course);
      } else if (mode == CourseAiMode.AI_ENABLED) {
        resumed += deferred.wakeParked(course, RULES_ENGINE_PENDING);
      }
    }
    return resumed;
  }

  private void closeWithoutAi(UUID course) {
    List<UUID> closed = deferred.completeParked(course, RULES_ENGINE_PENDING);
    LOG.info(
        "Curso {} confirmado sin IA: {} intentos en espera cerrados sin evaluar {}",
        course,
        closed.size(),
        closed);
  }

  /** Cierra la fila diferida de un intento que ya cerró sin nota. No anuncia
   * recuperación: el evaluador nunca llegó a responder.
   * @param attemptId intento que ya publicó `SCORE_NOT_EVALUATED` */
  public void recordAlreadyNotEvaluated(UUID attemptId) {
    closeDeferredRow(attemptId, false);
  }

  /** Cierra la fila diferida de un intento que ya tenía su evaluación.
   * @param attemptId intento ya evaluado */
  public void recordAlreadyScored(UUID attemptId) {
    closeDeferredRow(attemptId, true);
  }

  /** Cierra la fila diferida del intento y, si era la última de su incidente,
   * el incidente.
   * @param attemptId intento cuya fila se cierra
   * @param recovered {@code true} si el cierre se debe a que se evaluó */
  private void closeDeferredRow(UUID attemptId, boolean recovered) {
    deferred.markCompleted(attemptId).ifPresent(id -> closeIncidentIfDrained(id, recovered));
  }

  /** Deja constancia del saneado de la transcripción que va al proveedor
   * (huellas, reglas y señales, sin texto del alumno), una vez por intento y
   * no en cada reintento. No es evidencia de largo plazo: la retención del
   * log no la define este servicio (US #4993).
   * @param attemptId intento que se va a evaluar
   * @param screened resultado de sanear la transcripción */
  public void recordTranscriptScreen(UUID attemptId, EvaluatorTranscriptScreen.Screened screened) {
    LOG.info(
        "Transcripción de {} saneada [requestId={}, traceparent={}, original={}, saneada={},"
            + " reglas={}, turnosAlumno={}, jailbreak={}, sospechosos={}, revision={}]",
        attemptId,
        MDC.get(TraceContext.REQUEST_ID_MDC_KEY),
        MDC.get(TraceContext.TRACEPARENT_MDC_KEY),
        screened.originalHash(),
        screened.sanitizedHash(),
        screened.rules(),
        screened.signals().learnerTurns(),
        screened.jailbreakTurns(),
        screened.suspiciousTurns(),
        screened.reviewSignals());
    screened.reviewSignals().forEach(metrics::recordReviewFlag);
    if (screened.signals().noLearnerTurnRecognized()) {
      // El rol del alumno pudo haber cambiado en ATTEMPT_CLOSED: sin este aviso
      // la
      // métrica de señales quedaría en cero sin que nadie lo note.
      LOG.warn(
          "Transcripción de {} con {} turnos y ninguno reconocido como del alumno: no se revisó",
          attemptId,
          screened.signals().turns());
    }
    metrics.recordTranscriptSignals("jailbreak", screened.jailbreakTurns());
    metrics.recordTranscriptSignals("suspicious", screened.suspiciousTurns());
  }

  /** Guarda la marca de revisión del intento si su transcripción tiene señales
   * (US #5002). Se llama en cada pasada, reintentos incluidos: repetirla no
   * cambia nada, y así la marca no depende de que la primera pasada termine.
   * @param attempt intento que se va a evaluar
   * @param screened resultado de sanear la transcripción */
  public void recordReviewFlag(ClosedAttempt attempt, EvaluatorTranscriptScreen.Screened screened) {
    if (!screened.reviewSignals().isEmpty()) {
      reviewFlags.flag(attempt.attemptId(), attempt.courseCohortId(), screened.reviewSignals());
    }
  }

  /** Cuenta una respuesta del evaluador rechazada por la guarda de salida. */
  public void recordJustificationLeak() {
    metrics.recordJustificationLeak();
  }

  /** Anuncia que un intento agotó sus reintentos y, si era el último abierto
   * de su incidente, lo cierra sin anunciar una recuperación que no ocurrió.
   * @param entry fila diferida que acaba de agotarse */
  public void recordRetryExhausted(DeferredRetryEntry entry) {
    DeferredRetryAttempt attempt = entry.attempt();
    events.enqueueForCourse(
        KafkaTopics.LLM_EVENTS,
        attempt.attemptId().toString(),
        SCORE_DEFERRED_RETRY_EXHAUSTED,
        new RetryExhausted(
            attempt.attemptId(),
            attempt.courseCohortId(),
            attempt.learnerId(),
            entry.retryCount(),
            Instant.now().toString()),
        attempt.courseCohortId());
    closeIncidentIfDrained(attempt.incidentId(), false);
  }

  /** Cierra el incidente cuando ya no le queda ningún intento por reintentar.
   * Solo quien lo cierra publica la recuperación, y únicamente si el cierre
   * se debe a que el evaluador volvió a responder.
   * @param incidentId incidente de la fila que terminó, o {@code null}
   * @param recovered {@code true} si terminó porque se evaluó el intento */
  private void closeIncidentIfDrained(UUID incidentId, boolean recovered) {
    if (incidentId == null || deferred.countOpenByIncident(incidentId) > 0) {
      return;
    }
    if (incidents.resolveIncident(incidentId) && recovered) {
      // De plataforma, sin organización: un incidente del evaluador abarca a
      // todas las cohortes, igual que EVALUATOR_UNAVAILABLE.
      events.enqueue(
          KafkaTopics.LLM_EVENTS,
          incidentId.toString(),
          EVALUATOR_RECOVERED,
          new EvaluatorRecovered(incidentId, Instant.now().toString()));
    }
  }

  /** Publica `SCORE_DEFERRED`, deja el intento en la cola diferida y, si el
   * evaluador se cayó, abre un único incidente y lo anuncia. Registra la
   * métrica de diferimiento por motivo.
   * @param attempt intento que no se pudo evaluar
   * @param reason motivo ciego del diferimiento
   * @param retryFrom momento desde el cual se puede reintentar */
  public void recordDeferred(ClosedAttempt attempt, String reason, Instant retryFrom) {
    metrics.recordDeferred(reason);
    events.enqueueForCourse(
        KafkaTopics.LLM_EVENTS,
        attempt.attemptId().toString(),
        AttemptEvaluationService.SCORE_DEFERRED,
        new ScoreDeferred(
            attempt.attemptId(),
            attempt.courseCohortId(),
            attempt.learnerId(),
            reason,
            retryFrom.toString()),
        attempt.courseCohortId());
    Optional<OpenEvaluatorIncident> opened = Optional.empty();
    UUID incidentId = null;
    if (AttemptEvaluationService.MODEL_UNAVAILABLE.equals(reason)) {
      opened = incidents.openIncidentIfNone(reason, null);
      incidentId = opened.or(incidents::findOpenIncident).map(OpenEvaluatorIncident::id).orElse(null);
    }
    if (opened.isEmpty() && incidentId != null && scopeNotifier != null) {
      scopeNotifier.notifyCohortJoinedOpenIncident(incidentId, attempt.courseCohortId());
    }
    deferred.enqueue(
        new DeferredRetryAttempt(
            attempt.attemptId(),
            attempt.courseCohortId(),
            attempt.learnerId(),
            attempt.challengeId(),
            attempt.transcript(),
            incidentId),
        reason,
        retryFrom);
    // Después del enqueue, para que el alcance informado ya incluya este
    // intento.
    opened.ifPresent(incident -> publishUnavailable(incident, attempt.courseCohortId()));
  }

  /** Deja en la cola diferida un intento cuya evaluación falló por un error
   * inesperado. No publica evento ni abre incidente: es un motivo interno.
   * @param attempt intento que no se pudo evaluar
   * @param retryFrom momento desde el cual se puede reintentar */
  public void recordUnexpectedFailure(ClosedAttempt attempt, Instant retryFrom) {
    metrics.recordDeferred(UNEXPECTED_ERROR);
    deferred.enqueue(
        new DeferredRetryAttempt(
            attempt.attemptId(),
            attempt.courseCohortId(),
            attempt.learnerId(),
            attempt.challengeId(),
            attempt.transcript(),
            null),
        UNEXPECTED_ERROR,
        retryFrom);
  }

  private void publishUnavailable(OpenEvaluatorIncident incident, UUID courseCohortId) {
    // De plataforma, sin organización: la cohorte del payload solo es la que
    // abrió el incidente, que afecta al evaluador compartido.
    events.enqueue(
        KafkaTopics.LLM_EVENTS,
        incident.id().toString(),
        EVALUATOR_UNAVAILABLE,
        new EvaluatorUnavailable(
            incident.id(),
            incident.deploymentId(),
            incident.reasonCode(),
            incident.openedAt().toString(),
            courseCohortId,
            deferred.countOpenByIncident(incident.id())));
  }

  /** @param attemptId intento que agotó sus reintentos
   * @param courseCohortId cohorte del intento
   * @param learnerId alumno del intento
   * @param attemptCount reintentos hechos
   * @param occurredAt momento en que se agotaron */
  public record RetryExhausted(
      UUID attemptId,
      UUID courseCohortId,
      UUID learnerId,
      int attemptCount,
      String occurredAt) { }

  /** @param incidentId incidente resuelto
   * @param occurredAt momento de la recuperación */
  public record EvaluatorRecovered(
      UUID incidentId,
      String occurredAt) { }

  /** @param incidentId incidente de evaluador caído
   * @param deploymentId despliegue afectado, si se conoce
   * @param reasonCode código ciego del motivo
   * @param occurredAt momento de apertura del incidente
   * @param courseCohortId cohorte del intento que abrió el incidente
   * @param affectedAttemptCount diferidas abiertas del incidente */
  public record EvaluatorUnavailable(
      UUID incidentId,
      UUID deploymentId,
      String reasonCode,
      String occurredAt,
      UUID courseCohortId,
      int affectedAttemptCount) { }
}
