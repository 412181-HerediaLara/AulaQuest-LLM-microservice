package ar.edu.utn.frc.tup.piv.llm.application.worker;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.DeferredEvaluationRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.DeferredEvaluationRepository.DeferredAttempt;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.DeferredEvaluationRepository.DeferredEvaluationEntry;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ClosedAttempt;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.EvaluationOutcome;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationNotAssignedException;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationMetrics;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationOutcomeRecorder;
import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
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
 * reintentos. Al agotarlo, la fila queda como "pendiente prolongada". Antes
 * de cada pasada recupera las filas que quedaron {@code RUNNING} más allá del
 * lease, para que un proceso que murió a mitad de un reintento no las pierda. */
@Component
public class DeferredEvaluationRetryWorker {
  /** Motivo ciego de un reintento que falló por un error inesperado. */
  static final String RETRY_FAILED = "RETRY_FAILED";
  /** Motivo ciego de un reintento cuyo desafío ya no tiene calibración. */
  static final String CALIBRATION_NOT_ASSIGNED = "CALIBRATION_NOT_ASSIGNED";
  /** Exponente máximo del backoff, para no desbordar el desplazamiento. */
  private static final int MAX_BACKOFF_EXPONENT = 16;
  /** Registrador de alertas operativas del worker. */
  private static final Logger LOG = LoggerFactory.getLogger(DeferredEvaluationRetryWorker.class);

  /** Cola de intentos diferidos. */
  private final DeferredEvaluationRepository deferred;
  /** Evaluador de intentos. */
  private final AttemptEvaluationService evaluation;
  /** Eventos de salida e incidentes del evaluador. */
  private final EvaluationOutcomeRecorder recorder;
  /** Una transacción por reclamo y por reintento. */
  private final TransactionTemplate transactions;
  /** Lote, backoff base, tope del backoff y lease. */
  private final RetryPolicy policy;
  /** Métricas Micrometer del evaluador. */
  private final EvaluationMetrics metrics;

  /** @param deferredParam cola de intentos diferidos
   * @param evaluationParam evaluador de intentos
   * @param recorderParam eventos de salida e incidentes del evaluador
   * @param transactionManager administrador de transacciones del datasource
   * @param policyParam lote, backoff y lease de los reintentos
   * @param metricsParam métricas Micrometer del evaluador */
  public DeferredEvaluationRetryWorker(
      DeferredEvaluationRepository deferredParam,
      AttemptEvaluationService evaluationParam,
      EvaluationOutcomeRecorder recorderParam,
      PlatformTransactionManager transactionManager,
      RetryPolicy policyParam,
      EvaluationMetrics metricsParam) {
    this.deferred = deferredParam;
    this.evaluation = evaluationParam;
    this.recorder = recorderParam;
    this.transactions = new TransactionTemplate(transactionManager);
    this.policy = policyParam;
    this.metrics = metricsParam;
  }

  /** Recupera las filas vencidas, toma los intentos que toca reintentar y los
   * reintenta uno por uno. El {@code initialDelay} evita que corra apenas
   * arranca el servicio. */
  @Scheduled(
      fixedDelayString = "${llm.evaluation.deferred-retry.delay-ms:60000}",
      initialDelayString = "${llm.evaluation.deferred-retry.initial-delay-ms:60000}")
  public void retryDue() {
    transactions.executeWithoutResult(status -> releaseStale());
    List<DeferredEvaluationEntry> due =
        transactions.execute(status -> deferred.claimDueRetries(policy.batchSize()));
    if (due != null) {
      due.forEach(this::retry);
    }
    metrics.updateQueueCounts(deferred.countsByState());
  }

  /** Una fila {@code RUNNING} vieja vuelve a la cola; si ya no le quedaban
   * reintentos, se anuncia como agotada. */
  private void releaseStale() {
    for (DeferredEvaluationEntry released : deferred.releaseStaleRunning(policy.lease())) {
      LOG.warn(
          "El intento {} quedó RUNNING más allá del lease y se recuperó [estado={}]",
          released.attempt().attemptId(),
          released.state());
      if (DeferredEvaluationRepository.RETRY_EXHAUSTED.equals(released.state())) {
        announceExhausted(released);
      }
    }
  }

  private void retry(DeferredEvaluationEntry entry) {
    // Cada reintento es una operación propia: X-Request-Id y traceparent nuevos.
    MDC.put(TraceContext.REQUEST_ID_MDC_KEY, UUID.randomUUID().toString());
    MDC.put(TraceContext.TRACEPARENT_MDC_KEY, TraceContext.newRoot());
    try {
      transactions.executeWithoutResult(status -> retryInTransaction(entry));
    } catch (CalibrationNotAssignedException unassigned) {
      // No va a dead-letter: se perdería la transcripción guardada. Cuenta como
      // reintento fallido y, al agotarse, sale SCORE_DEFERRED_RETRY_EXHAUSTED.
      LOG.error(
          "El desafío del intento {} no tiene calibración asignada, no se reintenta"
              + " [cohorte={}]",
          entry.attempt().attemptId(),
          entry.attempt().courseCohortId());
      transactions.executeWithoutResult(status -> afterFailure(entry, CALIBRATION_NOT_ASSIGNED));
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

  /** Revalida la calibración y, si sigue vigente, reintenta la evaluación. Si el
   * intento se evalúa, el recorder ya cerró su fila y, si correspondía, el
   * incidente; acá solo queda el camino del diferimiento.
   * @param entry fila diferida tomada por el claim */
  private void retryInTransaction(DeferredEvaluationEntry entry) {
    DeferredAttempt attempt = entry.attempt();
    ClosedAttempt closed =
        new ClosedAttempt(
            attempt.attemptId(),
            attempt.courseCohortId(),
            attempt.learnerId(),
            attempt.challengeId(),
            attempt.transcript());
    // La compuerta corrió antes de la primera evaluación y la calibración pudo
    // dejar de ser válida mientras el intento esperaba: sin ella, sin modelo.
    if (recorder.deferToCalibration(closed)) {
      return;
    }
    EvaluationOutcome outcome = evaluation.retry(closed);
    if (outcome == EvaluationOutcome.DEFERRED) {
      // evaluate ya registró el motivo: se conserva.
      afterFailure(entry, null);
    }
  }

  private void afterFailure(DeferredEvaluationEntry entry, String reason) {
    Instant nextRetryAt = Instant.now().plus(policy.delayAfter(entry.retryCount()));
    if (deferred.recordRetryFailure(entry.attempt().attemptId(), reason, nextRetryAt)) {
      announceExhausted(entry);
    }
  }

  private void announceExhausted(DeferredEvaluationEntry entry) {
    LOG.error(
        "ALERTA: el intento {} agotó sus {} reintentos [cohorte={}]",
        entry.attempt().attemptId(),
        entry.retryCount(),
        entry.attempt().courseCohortId());
    recorder.recordRetryExhausted(entry);
  }

  /** @param batchSize intentos que toma cada pasada
   * @param baseDelay espera tras el primer reintento fallido
   * @param maxDelay tope de la espera entre reintentos
   * @param lease cuánto puede estar una fila {@code RUNNING} antes de recuperarla */
  public record RetryPolicy(int batchSize, Duration baseDelay, Duration maxDelay, Duration lease) {

    /** Backoff exponencial acotado: {@code base * 2^n}, con tope.
     * @param retryCount reintentos ya hechos
     * @return espera hasta el próximo reintento */
    public Duration delayAfter(int retryCount) {
      int exponent = Math.max(0, Math.min(retryCount, MAX_BACKOFF_EXPONENT));
      Duration delay = baseDelay.multipliedBy(1L << exponent);
      return delay.compareTo(maxDelay) > 0 ? maxDelay : delay;
    }
  }
}
