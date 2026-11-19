package ar.edu.utn.frc.tup.piv.llm.application.worker;

import ar.edu.utn.frc.tup.piv.llm.application.model.DeferredRetryAttempt;
import ar.edu.utn.frc.tup.piv.llm.application.model.DeferredRetryConfiguration;
import ar.edu.utn.frc.tup.piv.llm.application.model.DeferredRetryEntry;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.DeferredEvaluationRetryPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ClosedAttempt;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.EvaluationOutcome;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationNotAssignedException;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationOutcomeRecorder;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationExecution;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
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

/** Reintenta los intentos diferidos (US #369) con fases cortas y fencing,
 * sin transacción durante el proveedor, backoff exponencial acotado y un límite de
 * reintentos. Al agotarlo, la fila queda como "pendiente prolongada". Antes
 * de cada pasada recupera las filas que quedaron {@code RUNNING} más allá del
 * lease, para que un proceso que murió a mitad de un reintento no las pierda. */
@Component
public class DeferredEvaluationRetryWorker {
  /** Motivo ciego de un reintento que falló por un error inesperado. */
  static final String RETRY_FAILED = "RETRY_FAILED";
  /** Motivo ciego de un reintento cuyo desafío ya no tiene calibración. */
  static final String CALIBRATION_NOT_ASSIGNED = "CALIBRATION_NOT_ASSIGNED";
  /** Estado de una fila diferida que agotó todos sus reintentos. */
  private static final String RETRY_EXHAUSTED_STATE = "RETRY_EXHAUSTED";
  /** Registrador de alertas operativas del worker. */
  private static final Logger LOG = LoggerFactory.getLogger(DeferredEvaluationRetryWorker.class);

  /** Cola de intentos diferidos. */
  private final DeferredEvaluationRetryPort deferred;
  /** Evaluador de intentos. */
  private final AttemptEvaluationService evaluation;
  /** Eventos de salida e incidentes del evaluador. */
  private final EvaluationOutcomeRecorder recorder;
  /** Una transacción por reclamo y por reintento. */
  private final TransactionTemplate transactions;
  /** Lote, backoff base, tope del backoff y lease. */
  private final RetryPolicy policy;
  /** Propietario del lease durante las fases de evaluación. */
  private final EvaluationExecution execution;
  /** Organización del intento, instalada mientras se reintenta. */
  private final OrganizationScopeContext organizationScope;

  /** @param deferredParam cola de intentos diferidos
   * @param evaluationParam evaluador de intentos
   * @param recorderParam eventos de salida e incidentes del evaluador
   * @param transactionManager administrador de transacciones del datasource
   * @param policyParam lote, backoff y lease de los reintentos
   * @param organizationScopeParam scope de organización de cada reintento */
  public DeferredEvaluationRetryWorker(
      DeferredEvaluationRetryPort deferredParam,
      AttemptEvaluationService evaluationParam,
      EvaluationOutcomeRecorder recorderParam,
      PlatformTransactionManager transactionManager,
      RetryPolicy policyParam,
      OrganizationScopeContext organizationScopeParam) {
    this(deferredParam, evaluationParam, recorderParam, transactionManager, policyParam,
        organizationScopeParam, null);
  }

  @org.springframework.beans.factory.annotation.Autowired
  DeferredEvaluationRetryWorker(DeferredEvaluationRetryPort deferredParam,
      AttemptEvaluationService evaluationParam, EvaluationOutcomeRecorder recorderParam,
      PlatformTransactionManager transactionManager, RetryPolicy policyParam,
      OrganizationScopeContext organizationScopeParam,
      EvaluationExecution executionParam) {
    this.deferred = deferredParam;
    this.evaluation = evaluationParam;
    this.recorder = recorderParam;
    this.transactions = new TransactionTemplate(transactionManager);
    this.policy = policyParam;
    this.execution = executionParam;
    this.organizationScope = organizationScopeParam;
  }

  /** Recupera las filas vencidas, toma los intentos que toca reintentar y los
   * reintenta uno por uno. El {@code initialDelay} evita que corra apenas
   * arranca el servicio. */
  @Scheduled(
      fixedDelayString = "${llm.evaluation.deferred-retry.delay-ms:60000}",
      initialDelayString = "${llm.evaluation.deferred-retry.initial-delay-ms:60000}")
  public void retryDue() {
    transactions.executeWithoutResult(status -> releaseStale());
    // Vuelven a la cola los que esperaban una bolsa que ya tiene saldo.
    recorder.resumeBudgetParked(policy.batchSize());
    // Y los de cursos que dejaron de ser sin IA: se evalúan con el modelo.
    recorder.resumeRulesParked(policy.batchSize());
    // Y los que esperaban calibración: la del curso quedó vigente o venció el plazo.
    resumeCalibrationWaits();
    List<DeferredRetryEntry> due =
        transactions.execute(status -> deferred.claimDueRetries(policy.batchSize(), policy.lease()));
    if (due != null) {
      due.forEach(this::retrySafely);
    }
    recorder.updateQueueCounts(deferred.countsByState());
  }

  // Cada fila corre con la organización que la guarda.
  private void resumeCalibrationWaits() {
    try {
      recorder.resumeCalibrationParked(policy.batchSize(), (organization, work) -> {
        try (var ignored = organizationScope.bindOrganization(organization)) {
          work.run();
        }
      });
    } catch (RuntimeException failure) {
      LOG.error("No se pudieron revisar los intentos que esperan calibración [tipo={}]",
          failure.getClass().getSimpleName());
    }
  }

  /** Una fila {@code RUNNING} vieja vuelve a la cola; si ya no le quedaban
   * reintentos, se anuncia como agotada. */
  private void releaseStale() {
    for (DeferredRetryEntry released : deferred.releaseStaleRunning(policy.lease())) {
      LOG.warn(
          "El intento {} quedó RUNNING más allá del lease y se recuperó [estado={}]",
          released.attempt().attemptId(),
          released.state());
      if (released.organizationId() == null) {
        LOG.warn("El intento {} recuperado no tiene organización", released.attempt().attemptId());
        continue;
      }
      if (RETRY_EXHAUSTED_STATE.equals(released.state())) {
        try (var ignored = organizationScope.bindOrganization(released.organizationId())) {
          announceExhausted(released);
        }
      }
    }
  }

  // Una fila que falla al prepararse queda RUNNING hasta el lease; las demás siguen.
  private void retrySafely(DeferredRetryEntry entry) {
    if (entry.organizationId() == null) {
      LOG.warn("El intento {} reclamado no tiene organización", entry.attempt().attemptId());
      return;
    }
    try {
      retry(entry);
    } catch (RuntimeException failure) {
      LOG.error("No se pudo preparar el reintento de {} [tipo={}]", entry.attempt().attemptId(),
          failure.getClass().getSimpleName());
    }
  }

  private void retry(DeferredRetryEntry entry) {
    var previousContext = MDC.getCopyOfContextMap();
    // Cada reintento es una operación propia: X-Request-Id y traceparent
    // nuevos.
    MDC.put(TraceContext.REQUEST_ID_MDC_KEY, UUID.randomUUID().toString());
    MDC.put(TraceContext.TRACEPARENT_MDC_KEY, TraceContext.newRoot());
    try (var ignored = organizationScope.bindOrganization(entry.organizationId())) {
      // Cada organización tiene su política de reintentos.
      var persistedPolicy = deferred.currentPolicy();
      try {
        retryClaimed(entry);
      } catch (CalibrationNotAssignedException unassigned) {
        // No va a dead-letter: se perdería la transcripción guardada. Cuenta como
        // reintento fallido y, al agotarse, sale SCORE_DEFERRED_RETRY_EXHAUSTED.
        LOG.error(
            "El desafío del intento {} no tiene calibración asignada, no se reintenta"
                + " [cohorte={}]",
            entry.attempt().attemptId(),
            entry.attempt().courseCohortId());
        transactions.executeWithoutResult(
            status -> afterFailure(entry, CALIBRATION_NOT_ASSIGNED, persistedPolicy));
      } catch (RuntimeException unexpected) {
        LOG.error(
            "Falla inesperada al reintentar {} [cohorte={}, tipo={}]",
            entry.attempt().attemptId(),
            entry.attempt().courseCohortId(),
            unexpected.getClass().getSimpleName());
        transactions.executeWithoutResult(status -> afterFailure(entry, RETRY_FAILED, persistedPolicy));
      }
    } finally {
      TraceContext.restoreMdc(previousContext);
    }
  }

  /** Reintenta la evaluación. Si el intento se evalúa, o queda esperando su
   * calibración, el recorder ya cerró su fila y, si correspondía, el incidente;
   * acá solo queda el camino del diferimiento.
   * @param entry fila diferida tomada por el claim */
  private void retryClaimed(DeferredRetryEntry entry) {
    boolean renewed = Boolean.TRUE.equals(transactions.execute(status ->
        deferred.renewLease(entry.attempt().attemptId(), entry.leaseId(), policy.lease())));
    if (!renewed) {
      return;
    }
    DeferredRetryAttempt attempt = entry.attempt();
    ClosedAttempt closed =
        new ClosedAttempt(
            attempt.attemptId(),
            attempt.courseCohortId(),
            attempt.learnerId(),
            attempt.challengeId(),
            attempt.transcript());
    EvaluationOutcome outcome = execution == null ? evaluation.retry(closed)
        : execution.retry(attempt.attemptId(), entry.leaseId(), () -> evaluation.retry(closed));
    if (outcome == EvaluationOutcome.DEFERRED) {
      // evaluate ya registró el motivo: se conserva.
      transactions.executeWithoutResult(status -> afterFailure(entry, null, deferred.currentPolicy()));
    }
  }

  private void afterFailure(
      DeferredRetryEntry entry,
      String reason,
      DeferredRetryConfiguration persistedPolicy) {
    if (!deferred.lockLease(entry.attempt().attemptId(), entry.leaseId())) {
      return;
    }
    Instant nextRetryAt = Instant.now().plus(persistedPolicy.delayAfter(entry.retryCount()));
    if (deferred.recordRetryFailure(entry.attempt().attemptId(), reason, nextRetryAt)) {
      announceExhausted(entry);
    }
  }

  private void announceExhausted(DeferredRetryEntry entry) {
    LOG.error(
        "ALERTA: el intento {} agotó sus {} reintentos [cohorte={}]",
        entry.attempt().attemptId(),
        entry.retryCount(),
        entry.attempt().courseCohortId());
    recorder.recordRetryExhausted(entry);
  }

  /** Configuración de tamaño de lote y lease de las reclamaciones.
   * @param batchSize intentos que toma cada pasada
   * @param lease cuánto puede estar una fila {@code RUNNING} antes de recuperarla */
  public record RetryPolicy(int batchSize, Duration lease) { }
}
