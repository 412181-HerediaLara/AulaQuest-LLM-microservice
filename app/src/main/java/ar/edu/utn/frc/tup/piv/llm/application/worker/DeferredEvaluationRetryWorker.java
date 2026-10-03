package ar.edu.utn.frc.tup.piv.llm.application.worker;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.DeferredEvaluationRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.DeferredEvaluationRepository.DeferredAttempt;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.DeferredEvaluationRepository.DeferredEvaluationEntry;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.EvaluatorIncidentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ClosedAttempt;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.EvaluationOutcome;
import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaEventProducer;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Reintenta los intentos diferidos (US #369): cada reintento corre en su
 * propia transacción, con backoff exponencial acotado y un límite de
 * reintentos. Al agotarlo, la fila queda como "pendiente prolongada". */
@Component
public class DeferredEvaluationRetryWorker {
  /** Evento publicado cuando un intento agota sus reintentos. */
  public static final String SCORE_DEFERRED_RETRY_EXHAUSTED = "SCORE_DEFERRED_RETRY_EXHAUSTED";
  /** Evento publicado cuando se resuelve un incidente de evaluador caído. */
  public static final String EVALUATOR_RECOVERED = "EVALUATOR_RECOVERED";
  /** Motivo ciego de un reintento que falló por un error inesperado. */
  static final String RETRY_FAILED = "RETRY_FAILED";
  /** Exponente máximo del backoff, para no desbordar el desplazamiento. */
  private static final int MAX_BACKOFF_EXPONENT = 16;
  /** Registrador de alertas operativas del worker. */
  private static final Logger LOG = LoggerFactory.getLogger(DeferredEvaluationRetryWorker.class);

  /** Cola de intentos diferidos. */
  private final DeferredEvaluationRepository deferred;
  /** Evaluador de intentos. */
  private final AttemptEvaluationService evaluation;
  /** Incidentes de evaluador caído. */
  private final EvaluatorIncidentRepository incidents;
  /** Outbox transaccional de eventos. */
  private final KafkaEventProducer events;
  /** Una transacción por reclamo y por reintento. */
  private final TransactionTemplate transactions;
  /** Lote, backoff base y tope del backoff. */
  private final RetryPolicy policy;

  /** @param deferredParam cola de intentos diferidos
   * @param evaluationParam evaluador de intentos
   * @param incidentsParam incidentes de evaluador caído
   * @param eventsParam outbox transaccional de eventos
   * @param transactionManager administrador de transacciones del datasource
   * @param policyParam lote y backoff de los reintentos */
  public DeferredEvaluationRetryWorker(
      DeferredEvaluationRepository deferredParam,
      AttemptEvaluationService evaluationParam,
      EvaluatorIncidentRepository incidentsParam,
      KafkaEventProducer eventsParam,
      PlatformTransactionManager transactionManager,
      RetryPolicy policyParam) {
    this.deferred = deferredParam;
    this.evaluation = evaluationParam;
    this.incidents = incidentsParam;
    this.events = eventsParam;
    this.transactions = new TransactionTemplate(transactionManager);
    this.policy = policyParam;
  }

  /** Toma los intentos vencidos y los reintenta uno por uno. El
   * {@code initialDelay} evita que corra apenas arranca el servicio. */
  @Scheduled(
      fixedDelayString = "${llm.evaluation.deferred-retry.delay-ms:60000}",
      initialDelayString = "${llm.evaluation.deferred-retry.initial-delay-ms:60000}")
  public void retryDue() {
    List<DeferredEvaluationEntry> due =
        transactions.execute(status -> deferred.claimDueRetries(policy.batchSize()));
    if (due != null) {
      due.forEach(this::retry);
    }
  }

  private void retry(DeferredEvaluationEntry entry) {
    // Cada reintento es una operación propia: X-Request-Id y traceparent nuevos.
    MDC.put(TraceContext.REQUEST_ID_MDC_KEY, UUID.randomUUID().toString());
    MDC.put(TraceContext.TRACEPARENT_MDC_KEY, TraceContext.newRoot());
    try {
      transactions.executeWithoutResult(status -> retryInTransaction(entry));
    } catch (RuntimeException unexpected) {
      LOG.error(
          "Falla inesperada al reintentar {} [cohorte={}, tipo={}]",
          entry.attempt().attemptId(),
          entry.attempt().courseCohortId(),
          unexpected.getClass().getSimpleName());
      transactions.executeWithoutResult(status -> afterFailure(entry, RETRY_FAILED));
    } finally {
      MDC.remove(TraceContext.REQUEST_ID_MDC_KEY);
      MDC.remove(TraceContext.TRACEPARENT_MDC_KEY);
    }
  }

  private void retryInTransaction(DeferredEvaluationEntry entry) {
    DeferredAttempt attempt = entry.attempt();
    EvaluationOutcome outcome =
        evaluation.evaluate(
            new ClosedAttempt(
                attempt.attemptId(),
                attempt.courseCohortId(),
                attempt.learnerId(),
                attempt.transcript()));
    if (outcome == EvaluationOutcome.DEFERRED) {
      // evaluate ya registró el motivo: se conserva.
      afterFailure(entry, null);
    } else {
      resolveIncidentIfDrained(attempt.incidentId());
    }
  }

  private void afterFailure(DeferredEvaluationEntry entry, String reason) {
    DeferredAttempt attempt = entry.attempt();
    Instant nextRetryAt = Instant.now().plus(policy.delayAfter(entry.retryCount()));
    if (deferred.recordRetryFailure(attempt.attemptId(), reason, nextRetryAt)) {
      LOG.error(
          "ALERTA: el intento {} agotó sus {} reintentos [cohorte={}]",
          attempt.attemptId(),
          entry.retryCount(),
          attempt.courseCohortId());
      events.enqueue(
          KafkaTopics.LLM_EVENTS,
          attempt.attemptId().toString(),
          SCORE_DEFERRED_RETRY_EXHAUSTED,
          new RetryExhausted(
              attempt.attemptId(),
              attempt.courseCohortId(),
              attempt.learnerId(),
              entry.retryCount(),
              Instant.now().toString()));
    }
  }

  /** El incidente se resuelve recién cuando no le queda ningún intento por
   * reintentar; solo quien lo resuelve publica la recuperación.
   * @param incidentId incidente del intento que terminó evaluado */
  private void resolveIncidentIfDrained(UUID incidentId) {
    if (incidentId == null || deferred.countOpenByIncident(incidentId) > 0) {
      return;
    }
    if (incidents.resolveIncident(incidentId)) {
      events.enqueue(
          KafkaTopics.LLM_EVENTS,
          incidentId.toString(),
          EVALUATOR_RECOVERED,
          new EvaluatorRecovered(incidentId, Instant.now().toString()));
    }
  }

  /** @param batchSize intentos que toma cada pasada
   * @param baseDelay espera tras el primer reintento fallido
   * @param maxDelay tope de la espera entre reintentos */
  public record RetryPolicy(int batchSize, Duration baseDelay, Duration maxDelay) {

    /** Backoff exponencial acotado: {@code base * 2^n}, con tope.
     * @param retryCount reintentos ya hechos
     * @return espera hasta el próximo reintento */
    public Duration delayAfter(int retryCount) {
      int exponent = Math.max(0, Math.min(retryCount, MAX_BACKOFF_EXPONENT));
      Duration delay = baseDelay.multipliedBy(1L << exponent);
      return delay.compareTo(maxDelay) > 0 ? maxDelay : delay;
    }
  }

  /** @param attemptId intento que agotó sus reintentos
   * @param courseCohortId cohorte del intento
   * @param learnerId alumno del intento
   * @param attemptCount reintentos hechos
   * @param occurredAt momento en que se agotaron */
  public record RetryExhausted(
      UUID attemptId, UUID courseCohortId, UUID learnerId, int attemptCount, String occurredAt) { }

  /** @param incidentId incidente resuelto
   * @param occurredAt momento de la recuperación */
  public record EvaluatorRecovered(UUID incidentId, String occurredAt) { }
}
