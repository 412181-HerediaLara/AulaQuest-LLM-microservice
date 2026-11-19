package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluationLeasePort;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ClosedAttempt;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.EvaluationOutcome;
import ar.edu.utn.frc.tup.piv.llm.domain.notification.PermanentNotificationException;
import ar.edu.utn.frc.tup.piv.llm.domain.notification.TransientNotificationException;
import java.time.Duration;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Claim, inferencia y cierre con fencing, sin suspender transacciones exteriores. */
@Component
public final class EvaluationExecution {
  /** Cola durable que ya conserva transcript y lease. */
  private final EvaluationLeasePort claims;
  /** Transacciones cortas de preparación y persistencia. */
  private final TransactionTemplate transactions;
  /** Vigencia del primer procesamiento; la cola recupera los abandonados. */
  private final Duration lease;
  /** Propietario explícito, restaurado al terminar la ejecución. */
  private final ThreadLocal<Owner> owner = new ThreadLocal<>();

  /** @param claimsParam cola existente
   * @param manager administrador del datasource propio
   * @param leaseMinutes vigencia configurada del claim */
  public EvaluationExecution(EvaluationLeasePort claimsParam, PlatformTransactionManager manager,
      @Value("${llm.evaluation.deferred-retry.lease-minutes:30}") long leaseMinutes) {
    claims = claimsParam;
    transactions = new TransactionTemplate(manager);
    lease = Duration.ofMinutes(leaseMinutes);
  }

  /** @param attempt identidad y evidencia del evento
   * @param body preparación e inferencia, sin transacción exterior
   * @param unexpected persistencia del diferimiento inesperado
   * @return resultado del propietario o estado ya procesado */
  public EvaluationOutcome initial(ClosedAttempt attempt, Supplier<EvaluationOutcome> body, Runnable unexpected) {
    requireOutsideTransaction();
    var token = transactions.execute(status -> claims.claimInitial(attempt, lease));
    if (token == null || token.isEmpty()) {
      return claims.completed(attempt.attemptId()) ? EvaluationOutcome.COMPLETED : EvaluationOutcome.DEFERRED;
    }
    return owned(new Owner(attempt.attemptId(), token.get()), () -> {
      try {
        return body.get();
      } catch (RuntimeException failure) {
        return deferUnexpected(failure, unexpected);
      }
    });
  }

  private EvaluationOutcome deferUnexpected(RuntimeException failure, Runnable unexpected) {
    if (failure instanceof LostClaim || failure instanceof TransientNotificationException
        || failure instanceof PermanentNotificationException) {
      throw failure;
    }
    atomic(() -> {
      unexpected.run();
      return null;
    });
    return EvaluationOutcome.DEFERRED;
  }

  /** @param attemptId intento reclamado por el worker
   * @param leaseId token persistido del worker
   * @param body evaluación
   * @return resultado, sin tomar un claim inicial nuevo */
  public EvaluationOutcome retry(UUID attemptId, UUID leaseId, Supplier<EvaluationOutcome> body) {
    requireOutsideTransaction();
    return owned(new Owner(attemptId, leaseId), body);
  }

  /** @param <T> resultado de la fase corta
   * @param work escrituras/lecturas locales, nunca llamadas al modelo
   * @return resultado solo si el claim sigue vigente */
  public <T> T atomic(Supplier<T> work) {
    return transactions.execute(status -> {
      Owner current = owner.get();
      if (current == null || !claims.lockLease(current.attemptId(), current.leaseId())) {
        throw new LostClaim();
      }
      return work.get();
    });
  }

  /** Compatibilidad de fixtures sin Spring; producción siempre entrega execution.
   * @param execution ejecutor real o null en fixtures
   * @param work fase local
   * @param <T> resultado
   * @return resultado */
  static <T> T atomicOrDirect(EvaluationExecution execution, Supplier<T> work) {
    return execution == null ? work.get() : execution.atomic(work);
  }

  private EvaluationOutcome owned(Owner current, Supplier<EvaluationOutcome> body) {
    Owner previous = owner.get();
    owner.set(current);
    try {
      atomic(() -> null);
      return body.get();
    } finally {
      if (previous == null) {
        owner.remove();
      } else {
        owner.set(previous);
      }
    }
  }

  private static void requireOutsideTransaction() {
    if (TransactionSynchronizationManager.isActualTransactionActive()) {
      throw new IllegalStateException("La evaluación no puede invocar IA dentro de una transacción del consumidor");
    }
  }

  /** @param attemptId intento
   * @param leaseId propietario */
  private record Owner(UUID attemptId, UUID leaseId) { }

  /** Un worker sin permiso no puede publicar ni diferir trabajo ajeno. */
  public static final class LostClaim extends RuntimeException {
    /** Identidad de serialización. */
    private static final long serialVersionUID = 1L;
  }
}
