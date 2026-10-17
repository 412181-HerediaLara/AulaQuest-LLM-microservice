package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.EconomicLedgerPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PhysicalAttemptPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicAccount;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicClaim;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.LogicalOperation;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.PhysicalEvidence;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.PriceSnapshot;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.ReservationState;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.TokenUsage;
import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.dao.DuplicateKeyException;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.never;

/** Recupera la garantía de #7903 sobre el adapter actual, sin afirmar atomicidad con mocks. */
class EconomicPersistenceFailureTest {
  private final UUID course = UUID.randomUUID();
  private final UUID student = UUID.randomUUID();
  private final UUID operationId = UUID.randomUUID();
  private final EconomicAccount account = new EconomicAccount(EconomicAccount.Kind.STUDENT, course, student);
  private final LogicalOperation.Trace trace = new LogicalOperation.Trace("synthetic-request", "synthetic-trace");
  private final AiCallAttribution attribution = new AiCallAttribution(AiCallDomain.TUTOR, course, student);

  @ParameterizedTest
  @ValueSource(strings = {"open", "reserve", "authorize", "confirm", "release", "record", "prepare",
      "recover", "recoverPhysical", "pending", "reconcile", "reconcilePrice"})
  void everyCommandNormalizesConnectionOpeningFailure(String command) throws Exception {
    DataSource source = mock(DataSource.class);
    var cause = new SQLException("synthetic-unavailable", "08006");
    when(source.getConnection()).thenThrow(cause);
    var adapter = new JdbcEconomicLedgerAdapter(new JdbcTemplate(source), new DataSourceTransactionManager(source));
    var failure = assertThrows(EconomicFailure.class, command(adapter, command)::run);
    assertEquals(EconomicFailure.Reason.PERSISTENCE_UNAVAILABLE, failure.reason());
    assertSame(cause, failure.getCause().getCause());
  }

  @Test
  void queryFailureRollsBackAndPreservesItsOriginalCause() throws Exception {
    var source = mock(DataSource.class);
    var cause = new SQLException("synthetic-query-failure", "08006");
    when(source.getConnection()).thenThrow(cause);
    var manager = mock(PlatformTransactionManager.class);
    var status = mock(TransactionStatus.class);
    when(manager.getTransaction(any(TransactionDefinition.class))).thenReturn(status);
    var adapter = new JdbcEconomicLedgerAdapter(new JdbcTemplate(source), manager);
    var failure = assertThrows(EconomicFailure.class, () -> adapter.pending(1));
    assertEquals(EconomicFailure.Reason.PERSISTENCE_UNAVAILABLE, failure.reason());
    assertSame(cause, failure.getCause().getCause());
    verify(manager).rollback(status);
    verify(manager, never()).commit(any());
  }

  @Test
  void unknownCommitOutcomeIsUnavailableAndNeverSilentlyRetried() {
    var manager = mock(PlatformTransactionManager.class);
    var status = mock(TransactionStatus.class);
    when(manager.getTransaction(any(TransactionDefinition.class))).thenReturn(status);
    var cause = new SQLException("synthetic-commit-unknown", "08006");
    doThrow(new TransactionSystemException("synthetic-commit", cause)).when(manager).commit(status);
    var adapter = new JdbcEconomicLedgerAdapter(mock(JdbcTemplate.class), manager);
    var failure = assertThrows(EconomicFailure.class, () -> adapter.pending(1));
    assertEquals(EconomicFailure.Reason.PERSISTENCE_UNAVAILABLE, failure.reason());
    assertSame(cause, failure.getCause().getCause());
    verify(manager).commit(status);
  }

  @Test
  void uniqueConstraintConflictRemainsAnIdempotencyConflict() {
    var jdbc = mock(JdbcTemplate.class);
    when(jdbc.query(anyString(), org.mockito.ArgumentMatchers.<RowMapper<EconomicLedgerPort.Pending>>any(), any(Object.class))).thenThrow(new DuplicateKeyException("synthetic-key"));
    var manager = mock(PlatformTransactionManager.class);
    when(manager.getTransaction(any(TransactionDefinition.class))).thenReturn(mock(TransactionStatus.class));
    var failure = assertThrows(EconomicFailure.class, () -> new JdbcEconomicLedgerAdapter(jdbc, manager).pending(1));
    assertEquals(EconomicFailure.Reason.IDEMPOTENCY_CONFLICT, failure.reason());
    assertInstanceOf(DuplicateKeyException.class, failure.getCause());
  }

  private Runnable command(JdbcEconomicLedgerAdapter adapter, String name) {
    var attempt = new EconomicLedgerPort.Attempt(UUID.randomUUID(), 1, new EconomicLedgerPort.Target("synthetic", "m", null), null);
    var claim = new EconomicClaim(operationId, UUID.randomUUID(), 1);
    var physical = new PhysicalAttemptPort.Operation(operationId, ModelFunction.TUTOR, attribution, trace);
    var price = new PriceSnapshot(BigDecimal.ONE, BigDecimal.ONE, "synthetic-price", Instant.EPOCH);
    return switch (name) {
      case "open" -> () -> adapter.open(new EconomicLedgerPort.AccountOpening(account, Instant.EPOCH, BigDecimal.ZERO, "synthetic"));
      case "reserve" -> () -> adapter.reserve(new LogicalOperation(
          new LogicalOperation.Key("synthetic", "op", UUID.randomUUID(), "a".repeat(64)), account,
          new LogicalOperation.Terms(ModelFunction.TUTOR, "synthetic", BigDecimal.ONE), trace, attribution), Duration.ofMinutes(1));
      case "authorize" -> () -> adapter.authorize(claim, attempt);
      case "confirm" -> () -> adapter.confirm(claim, attempt.id());
      case "release" -> () -> adapter.release(claim);
      case "record" -> () -> adapter.record(attempt.id(), new PhysicalEvidence(PhysicalEvidence.Outcome.UNKNOWN, TokenUsage.unknown(), 0));
      case "prepare" -> () -> adapter.prepare(new PhysicalAttemptPort.Request(physical, attempt, Instant.now().plusSeconds(30)));
      case "recover" -> () -> adapter.recover(1);
      case "recoverPhysical" -> () -> adapter.recoverPhysical(1);
      case "pending" -> () -> adapter.pending(1);
      case "reconcile" -> () -> adapter.reconcile(operationId, 1, ReservationState.CONFIRMED, "synthetic-evidence");
      case "reconcilePrice" -> () -> adapter.reconcilePrice(new PhysicalAttemptPort.PriceResolution(attempt.id(), price, "synthetic"));
      default -> throw new IllegalArgumentException(name);
    };
  }
}
