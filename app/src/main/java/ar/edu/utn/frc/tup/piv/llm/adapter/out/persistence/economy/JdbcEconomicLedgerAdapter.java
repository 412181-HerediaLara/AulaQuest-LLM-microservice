package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.EconomicLedgerPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ExposureResolutionPort;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.credits.CreditLedgerJournal;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PhysicalAttemptPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCostLedgerPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.IndividualBudgetPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuditLoggingPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationIdempotencyPort;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import org.springframework.beans.factory.annotation.Autowired;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicAccount;
import java.math.BigDecimal;
import com.fasterxml.jackson.databind.ObjectMapper;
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
public final class JdbcEconomicLedgerAdapter
    implements EconomicLedgerPort, PhysicalAttemptPort, ProviderCostLedgerPort, IndividualBudgetPort, ExposureResolutionPort {
  /** Cota técnica de queries dentro de cada transacción económica. */
  private static final int TRANSACTION_TIMEOUT_SECONDS = 2;
  /** Transacciones propias; jamás se extienden alrededor de la red. */
  private final TransactionTemplate transactions;
  /** Joined provenance for upgraded financial mutations. */
  private final CreditLedgerJournal creditJournal;
  /** Comando masivo con transacción y respuesta durable propias. */
  private final BulkCreditTopUps bulkTopUps;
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
  /** Solicitudes variables del ledger canónico. */
  private final ProviderCostRequests costRequests;
  /** Autorización física por costo. */
  private final ProviderCostAttempts costAttempts;
  /** Liquidación de la misma evidencia física. */
  private final ProviderCostSettlement settlement;
  /** Lock de cohorte para lecturas financieras consistentes. */
  private final EconomicSql sql;
  /** Crédito sobre las asignaciones existentes. */
  private final IndividualBudgetCredits budgetCredits;
  /** Resolución administrativa de exposiciones PROVIDER_COST sin usage. */
  private final ProviderCostExposureResolutions exposures;
  /** Lectura de las exposiciones que esa resolución puede cerrar. */
  private final ProviderCostExposureListing exposureListing;

  /** @param jdbc base propia del servicio
   * @param manager coordinador de transacciones */
  public JdbcEconomicLedgerAdapter(JdbcTemplate jdbc, PlatformTransactionManager manager) {
    this(jdbc, manager, null, null, null);
  }

  /** @param jdbc base propia
   * @param manager transacciones
   * @param audit auditoría obligatoria del crédito */
  public JdbcEconomicLedgerAdapter(JdbcTemplate jdbc, PlatformTransactionManager manager, AuditLoggingPort audit) {
    this(jdbc, manager, audit, null, null);
  }

  /** Dependencias del comando masivo idempotente.
   * @param jdbc base propia
   * @param manager transacciones
   * @param audit auditoría del ledger
   * @param idempotencyParam respuesta durable
   * @param mapperParam serialización durable */
  @Autowired
  public JdbcEconomicLedgerAdapter(JdbcTemplate jdbc, PlatformTransactionManager manager, AuditLoggingPort audit,
      VerificationIdempotencyPort idempotencyParam, ObjectMapper mapperParam) {
    this.transactions = new TransactionTemplate(manager);
    this.creditJournal = new CreditLedgerJournal(jdbc);
    this.transactions.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    this.transactions.setTimeout(TRANSACTION_TIMEOUT_SECONDS);
    this.sql = new EconomicSql(jdbc);
    this.accounts = new EconomicAccounts(jdbc, sql);
    this.operations = new EconomicOperations(jdbc, sql, accounts);
    this.attempts = new EconomicAttempts(jdbc, sql, operations);
    this.recovery = new EconomicRecovery(jdbc, sql, operations);
    this.physical = new StandalonePhysicalAttempts(jdbc, sql, attempts);
    this.costRequests = new ProviderCostRequests(jdbc, sql, accounts);
    this.settlement = new ProviderCostSettlement(jdbc, sql);
    this.costAttempts = new ProviderCostAttempts(jdbc, sql, costRequests, attempts, settlement);
    this.budgetCredits = new IndividualBudgetCredits(jdbc, sql, accounts, audit);
    this.bulkTopUps = new BulkCreditTopUps(manager, idempotencyParam, mapperParam, accounts, sql, budgetCredits);
    this.exposures = new ProviderCostExposureResolutions(jdbc, sql, operations, audit, mapperParam);
    this.exposureListing = new ProviderCostExposureListing(jdbc);
  }

  /** {@inheritDoc} */
  @Override
  public ExposureResolutionPort.Resolution resolveExposure(ExposureResolutionPort.Command command) {
    return write(() -> exposures.resolve(command));
  }

  /** {@inheritDoc} */
  @Override
  public ExposureResolutionPort.Exposures pendingExposures(ExposureResolutionPort.Query query) {
    return exposureListing.list(query);
  }

  /** {@inheritDoc} */
  @Override
  public Initialization initialize(AccountOpening opening, BigDecimal initialUsd, CallerIdentity actor) {
    return write(() -> budgetCredits.initialize(opening, initialUsd, actor));
  }

  /** {@inheritDoc} */
  @Override
  public Credit topUp(TopUp command) {
    return write(() -> budgetCredits.topUp(command));
  }

  /** {@inheritDoc} */
  @Override
  public BulkTopUpResult topUpBulk(BulkTopUp bulk) {
    return bulkTopUps.topUp(bulk);
  }

  /** {@inheritDoc} */
  @Override
  public CoursePoolSnapshot coursePool(UUID course) {
    return command(() -> {
      sql.lock(course);
      return bulkTopUps.pool(course);
    });
  }

  /** {@inheritDoc} */
  @Override
  public Initialization initialization(UUID accountId) {
    return command(() -> budgetCredits.initialization(accountId));
  }

  /** {@inheritDoc} */
  @Override
  public Snapshot snapshot(EconomicAccount account) {
    return command(() -> {
      sql.lock(account.courseCohortId());
      return new Snapshot(accounts.balance(account), budgetCredits.initialization(account.id()),
          budgetCredits.allocationVersion(account), sql.now());
    });
  }

  /** {@inheritDoc} */
  @Override
  public List<Credit> credits(UUID course, UUID student, UUID cursor, int limit) {
    return command(() -> budgetCredits.credits(course, student, cursor, limit));
  }

  /** {@inheritDoc} */
  @Override
  public Admission begin(ProviderCostLedgerPort.Request request) {
    return write(() -> costRequests.begin(request));
  }

  /** {@inheritDoc} */
  @Override
  public boolean authorize(Claim claim, PhysicalAttemptPort.Request attempt, BigDecimal maximumUsd) {
    return write(() -> costAttempts.authorize(claim, attempt, maximumUsd));
  }

  /** {@inheritDoc} */
  @Override
  public void finish(Claim claim) {
    write(() -> {
      costAttempts.finish(claim);
      return null;
    });
  }

  /** {@inheritDoc} */
  @Override
  public Balance balance(EconomicAccount account) {
    return command(() -> {
      sql.lock(account.courseCohortId());
      return accounts.balance(account);
    });
  }

  /** {@inheritDoc} */
  @Override
  public BigDecimal capacity(Claim claim) {
    return command(() -> costRequests.capacity(claim));
  }

  /** {@inheritDoc} */
  @Override
  public int recoverRequests(int limit) {
    return write(() -> costAttempts.recover(limit));
  }

  /** {@inheritDoc} */
  @Override
  public boolean prepare(PhysicalAttemptPort.Request request) {
    return write(() -> physical.prepare(request));
  }

  /** {@inheritDoc} */
  @Override
  public int recoverPhysical(int limit) {
    return write(() -> physical.recover(limit));
  }

  /** {@inheritDoc} */
  @Override
  public void reconcilePrice(PhysicalAttemptPort.PriceResolution resolution) {
    write(() -> {
      attempts.reconcilePrice(resolution);
      settlement.settle(resolution.attemptId());
      return null;
    });
  }

  /** {@inheritDoc} */
  @Override
  public void open(AccountOpening opening) {
    write(() -> {
      accounts.open(opening);
      return null;
    });
  }

  /** {@inheritDoc} */
  @Override
  public Reservation reserve(LogicalOperation operation, Duration lease) {
    return write(() -> operations.reserve(operation, lease));
  }

  /** {@inheritDoc} */
  @Override
  public boolean authorize(EconomicClaim claim, Attempt attempt) {
    return write(() -> attempts.authorize(claim, attempt));
  }

  /** {@inheritDoc} */
  @Override
  public void record(UUID attemptId, PhysicalEvidence evidence) {
    write(() -> {
      attempts.record(attemptId, evidence);
      settlement.settle(attemptId);
      return null;
    });
  }

  /** {@inheritDoc} */
  @Override
  public void confirm(EconomicClaim claim, UUID winningAttempt) {
    write(() -> {
      attempts.confirm(claim, winningAttempt);
      return null;
    });
  }

  /** {@inheritDoc} */
  @Override
  public void release(EconomicClaim claim) {
    write(() -> {
      operations.release(claim);
      return null;
    });
  }

  /** {@inheritDoc} */
  @Override
  public int recover(int limit) {
    return write(() -> recovery.recover(limit));
  }

  /** {@inheritDoc} */
  @Override
  public List<Pending> pending(int limit) {
    return command(() -> recovery.pending(limit));
  }

  /** {@inheritDoc} */
  @Override
  public void reconcile(UUID operationId, long generation, ReservationState resolution, String evidenceReference) {
    write(() -> {
      recovery.reconcile(operationId, generation, resolution, evidenceReference);
      return null;
    });
  }

  private <T> T write(Supplier<T> action) {
    return command(() -> {
      creditJournal.begin();
      T result = action.get();
      creditJournal.flush();
      return result;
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
