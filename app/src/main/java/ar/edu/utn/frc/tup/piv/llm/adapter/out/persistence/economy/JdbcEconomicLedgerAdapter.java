package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.EconomicLedgerPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PhysicalAttemptPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicClaim;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.LogicalOperation;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.PhysicalEvidence;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.ReservationState;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Adapter interno. Cada comando confirma su transacción antes de retornar. */
@Component
public final class JdbcEconomicLedgerAdapter implements EconomicLedgerPort, PhysicalAttemptPort {
  /** Cota técnica de queries dentro de cada transacción económica. */
  private static final int TRANSACTION_TIMEOUT_SECONDS = 2;
  /** Transacciones propias; jamás se extienden alrededor de la red. */
  private final TransactionTemplate transactions;
  /** Cortes históricos y fuente vigente de asignaciones. */
  private final EconomicAccounts accounts;
  /** Operaciones y fencing. */
  private final EconomicOperations operations;
  /** Intentos físicos canónicos. */
  private final EconomicAttempts attempts;
  /** Intentos físicos sin ledger lógico. */
  private final StandalonePhysicalAttempts physical;
  /** Recuperación y reconciliación. */
  private final EconomicRecovery recovery;

  /** @param jdbc base propia del servicio
   * @param manager coordinador de transacciones */
  public JdbcEconomicLedgerAdapter(JdbcTemplate jdbc, PlatformTransactionManager manager) {
    this.transactions = new TransactionTemplate(manager);
    this.transactions.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    this.transactions.setTimeout(TRANSACTION_TIMEOUT_SECONDS);
    var sql = new EconomicSql(jdbc);
    this.accounts = new EconomicAccounts(jdbc, sql);
    this.operations = new EconomicOperations(jdbc, sql, accounts);
    this.attempts = new EconomicAttempts(jdbc, sql, operations);
    this.recovery = new EconomicRecovery(jdbc, sql, operations);
    this.physical = new StandalonePhysicalAttempts(jdbc, sql, attempts);
  }

  /** {@inheritDoc} */
  @Override
  public boolean prepare(PhysicalAttemptPort.Request request) {
    return command(() -> physical.prepare(request));
  }

  /** {@inheritDoc} */
  @Override
  public int recoverPhysical(int limit) {
    return command(() -> physical.recover(limit));
  }

  /** {@inheritDoc} */
  @Override
  public void reconcilePrice(PhysicalAttemptPort.PriceResolution resolution) {
    command(() -> {
      attempts.reconcilePrice(resolution);
      return null;
    });
  }

  /** {@inheritDoc} */
  @Override
  public void open(AccountOpening opening) {
    command(() -> {
      accounts.open(opening);
      return null;
    });
  }

  /** {@inheritDoc} */
  @Override
  public Reservation reserve(LogicalOperation operation, Duration lease) {
    return command(() -> operations.reserve(operation, lease));
  }

  /** {@inheritDoc} */
  @Override
  public boolean authorize(EconomicClaim claim, Attempt attempt) {
    return command(() -> attempts.authorize(claim, attempt));
  }

  /** {@inheritDoc} */
  @Override
  public void record(UUID attemptId, PhysicalEvidence evidence) {
    command(() -> {
      attempts.record(attemptId, evidence);
      return null;
    });
  }

  /** {@inheritDoc} */
  @Override
  public void confirm(EconomicClaim claim, UUID winningAttempt) {
    command(() -> {
      attempts.confirm(claim, winningAttempt);
      return null;
    });
  }

  /** {@inheritDoc} */
  @Override
  public void release(EconomicClaim claim) {
    command(() -> {
      operations.release(claim);
      return null;
    });
  }

  /** {@inheritDoc} */
  @Override
  public int recover(int limit) {
    return command(() -> recovery.recover(limit));
  }

  /** {@inheritDoc} */
  @Override
  public List<Pending> pending(int limit) {
    return command(() -> recovery.pending(limit));
  }

  /** {@inheritDoc} */
  @Override
  public void reconcile(UUID operationId, long generation, ReservationState resolution, String evidenceReference) {
    command(() -> {
      recovery.reconcile(operationId, generation, resolution, evidenceReference);
      return null;
    });
  }

  private <T> T command(Supplier<T> action) {
    if (TransactionSynchronizationManager.isActualTransactionActive()) {
      throw new IllegalStateException("La frontera económica requiere un comando fuera de transacciones ajenas");
    }
    try {
      return transactions.execute(status -> action.get());
    } catch (DuplicateKeyException conflict) {
      throw new EconomicFailure(EconomicFailure.Reason.IDEMPOTENCY_CONFLICT, conflict);
    } catch (DataAccessException | TransactionException unavailable) {
      throw new EconomicFailure(EconomicFailure.Reason.PERSISTENCE_UNAVAILABLE, unavailable);
    }
  }
}
