package ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.EconomicLedgerPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PhysicalAttemptPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicAccount;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicClaim;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.LogicalOperation;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.PhysicalEvidence;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.PriceSnapshot;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.ReservationState;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.TokenUsage;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.dao.DataAccessResourceFailureException;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;

class GatewayEconomicExecutorTest {
  private final EconomicLedgerPort ledger = mock(EconomicLedgerPort.class);
  private final PhysicalAttemptPort physical = mock(PhysicalAttemptPort.class);
  private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
  private final EconomicTelemetry telemetry = new EconomicTelemetry(registry);
  private final AtomicBoolean timeAvailable = new AtomicBoolean(true);
  private final AtomicInteger calls = new AtomicInteger();
  private final UUID course = UUID.randomUUID();
  private final UUID student = UUID.randomUUID();

  @Test
  void configurationDefaultsDisableObservationAndCharging() {
    new ApplicationContextRunner()
        .withBean(EconomicLedgerPort.class, () -> ledger)
        .withBean(PhysicalAttemptPort.class, () -> physical)
        .withBean(EconomicTelemetry.class, () -> telemetry)
        .withUserConfiguration(GatewayEconomicExecutor.class)
        .run(context -> {
          var executor = context.getBean(GatewayEconomicExecutor.class);
          assertReason(EconomicFailure.Reason.MISSING_CONFIGURATION, () -> executor.begin(command(), Duration.ofSeconds(10)));
          assertReason(EconomicFailure.Reason.MISSING_CONFIGURATION,
              () -> executor.executeObserved(request(), invocation(this::answer, value -> { })));
          verifyNoInteractions(ledger, physical);
        });
  }

  @Test
  void observationDoesNotNeedPayerOrTariffAndCannotCharge() {
    var executor = executor(true, false);
    var request = request();
    when(physical.prepare(request)).thenReturn(true);
    assertEquals("synthetic-answer", executor.executeObserved(request, invocation(this::answer, value -> { })));
    verify(physical).record(eq(request.attempt().id()), argThat(value -> value.outcome() == PhysicalEvidence.Outcome.VALID));
    verifyNoInteractions(ledger);
    assertReason(EconomicFailure.Reason.MISSING_CONFIGURATION, () -> executor.begin(command(), Duration.ofSeconds(10)));
    assertEquals(1, calls.get());
  }

  @Test
  void preparationFailureOrReplayNeverCallsProvider() {
    var executor = executor(true, false);
    var request = request();
    when(physical.prepare(request)).thenThrow(new DataAccessResourceFailureException("synthetic-db-failure"));
    assertThrows(DataAccessResourceFailureException.class,
        () -> executor.executeObserved(request, invocation(this::answer, value -> { })));
    assertEquals(0, calls.get());
    reset(physical);
    when(physical.prepare(request)).thenReturn(false);
    assertReason(EconomicFailure.Reason.ATTEMPT_IN_FLIGHT,
        () -> executor.executeObserved(request, invocation(this::answer, value -> { })));
    assertEquals(0, calls.get());
    verify(physical, never()).record(any(), any());
  }

  @Test
  void durableObservationPrecedesLogicalConfirmation() {
    var executor = executor(true, true);
    var session = session(executor);
    var attempt = attempt(1);
    when(ledger.authorize(session.reservation().claim(), attempt)).thenReturn(true);
    assertEquals("synthetic-answer", executor.executeProtected(session, attempt, invocation(this::answer, value -> { })));
    var order = inOrder(ledger, physical);
    order.verify(ledger).reserve(eq(session.command()), any());
    order.verify(ledger).authorize(session.reservation().claim(), attempt);
    order.verify(physical).record(eq(attempt.id()), any());
    order.verify(ledger).confirm(session.reservation().claim(), attempt.id());
    verify(ledger, never()).release(any());
  }

  @Test
  void physicalPersistenceFailureCannotBecomeAConfirmedCharge() {
    var executor = executor(true, true);
    var session = session(executor);
    var attempt = attempt(1);
    when(ledger.authorize(any(), eq(attempt))).thenReturn(true);
    doThrow(new DataAccessResourceFailureException("synthetic-db-failure")).when(physical).record(any(), any());
    assertThrows(DataAccessResourceFailureException.class,
        () -> executor.executeProtected(session, attempt, invocation(this::answer, value -> { })));
    assertEquals(1, calls.get());
    verify(ledger, never()).confirm(any(), any());
    assertEquals(1, registry.get("llm.gateway.economy.persistence").tag("result", "FAILED").counter().count());
  }

  @Test
  void invalidResponseKeepsPhysicalUsageWithoutLogicalCharge() {
    var executor = executor(true, true);
    var session = session(executor);
    var attempt = attempt(1);
    when(ledger.authorize(any(), eq(attempt))).thenReturn(true);
    assertThrows(IllegalArgumentException.class, () -> executor.executeProtected(session, attempt,
        invocation(this::answer, value -> { throw new IllegalArgumentException("synthetic-invalid"); })));
    verify(physical).record(eq(attempt.id()), argThat(value -> value.outcome() == PhysicalEvidence.Outcome.INVALID
        && value.usage().inputTokens() == 7));
    verify(ledger, never()).confirm(any(), any());
    verify(ledger, never()).release(any());
  }

  @Test
  void timeoutKeepsUnknownCostAndDoesNotReleaseFunds() {
    var executor = executor(true, true);
    var session = session(executor);
    var attempt = attempt(1);
    when(ledger.authorize(any(), eq(attempt))).thenReturn(true);
    assertThrows(ModelTimeoutException.class, () -> executor.executeProtected(session, attempt,
        invocation(() -> { throw new ModelTimeoutException("synthetic-timeout"); }, value -> { })));
    verify(physical).record(eq(attempt.id()), argThat(value -> value.outcome() == PhysicalEvidence.Outcome.TIMEOUT
        && value.usage().quality() == TokenUsage.Quality.UNKNOWN));
    verify(ledger, never()).confirm(any(), any());
    verify(ledger, never()).release(any());
  }

  @Test
  void lateValidResultRecordsUsageButCannotConfirmLogicalCharge() {
    var executor = executor(true, true);
    var session = session(executor);
    var attempt = attempt(1);
    when(ledger.authorize(any(), eq(attempt))).thenReturn(true);
    assertThrows(ModelTimeoutException.class, () -> executor.executeProtected(session, attempt,
        invocation(() -> { timeAvailable.set(false); return answer(); }, value -> { })));
    verify(physical).record(eq(attempt.id()), argThat(value -> value.outcome() == PhysicalEvidence.Outcome.VALID
        && value.usage().inputTokens() == 7));
    verify(ledger, never()).confirm(any(), any());
  }

  @Test
  void expiredDeadlineOrRejectedAdmissionCannotReachPhysicalBoundary() {
    var executor = executor(true, false);
    timeAvailable.set(false);
    assertThrows(ModelTimeoutException.class, () -> executor.executeObserved(request(), invocation(this::answer, value -> { })));
    timeAvailable.set(true);
    var callbacks = new EconomicInvocation.Callbacks<String>(() -> { throw new IllegalStateException("synthetic-budget"); },
        this::answer, value -> TokenUsage.unknown(), value -> { });
    assertThrows(IllegalStateException.class,
        () -> executor.executeObserved(request(), new EconomicInvocation<>(callbacks, () -> Duration.ofSeconds(1))));
    assertEquals(0, calls.get());
    verifyNoInteractions(physical, ledger);
  }

  @Test
  void failoverUsesSameReservationAndOnlyWinningCandidateConfirms() {
    var executor = executor(true, true);
    var session = session(executor);
    var a = attempt(1);
    var b = attempt(2);
    var c = attempt(3);
    when(ledger.authorize(any(), any())).thenReturn(true);
    assertThrows(IllegalStateException.class, () -> executor.executeProtected(session, a,
        invocation(() -> { throw new IllegalStateException("synthetic-failure"); }, value -> { })));
    assertThrows(ModelTimeoutException.class, () -> executor.executeProtected(session, b,
        invocation(() -> { throw new ModelTimeoutException("synthetic-timeout"); }, value -> { })));
    assertEquals("synthetic-answer", executor.executeProtected(session, c, invocation(this::answer, value -> { })));
    verify(ledger, times(1)).reserve(any(), any());
    verify(ledger, times(1)).confirm(any(), eq(c.id()));
    verify(physical, times(3)).record(any(), any());
  }

  @Test
  void staleConfirmationIsNotRetriedAndKeepsKnownPhysicalEvidence() {
    var executor = executor(true, true);
    var session = session(executor);
    var attempt = attempt(1);
    when(ledger.authorize(any(), any())).thenReturn(true);
    doThrow(new EconomicFailure(EconomicFailure.Reason.STALE_CLAIM)).when(ledger).confirm(any(), any());
    assertReason(EconomicFailure.Reason.STALE_CLAIM,
        () -> executor.executeProtected(session, attempt, invocation(this::answer, value -> { })));
    assertEquals(1, calls.get());
    verify(physical).record(eq(attempt.id()), any());
    verify(ledger, times(1)).confirm(any(), any());
  }

  @Test
  void cancellationRemainsUnknownAndMissingUsageCannotBecomeZeroCost() {
    var executor = executor(true, false);
    var request = request();
    when(physical.prepare(any())).thenReturn(true);
    assertThrows(CancellationException.class, () -> executor.executeObserved(request,
        invocation(() -> { throw new CancellationException(); }, value -> { })));
    var captor = ArgumentCaptor.forClass(PhysicalEvidence.class);
    verify(physical).record(eq(request.attempt().id()), captor.capture());
    assertEquals(PhysicalEvidence.Outcome.UNKNOWN, captor.getValue().outcome());
    assertNull(captor.getValue().cost(request.attempt().price()));
    assertEquals(1, registry.get("llm.gateway.economy.physical.cost.quality").tag("quality", "UNKNOWN").counter().count());
    assertTrue(registry.getMeters().stream().flatMap(meter -> meter.getId().getTags().stream())
        .noneMatch(tag -> tag.getValue().contains(student.toString())));
  }


  @Test
  void reservationFailureIsMeasuredWithoutDispatchOrRetry() {
    var executor = executor(true, true);
    var operation = command();
    var failure = new EconomicFailure(EconomicFailure.Reason.PERSISTENCE_UNAVAILABLE);
    when(ledger.reserve(eq(operation), any())).thenThrow(failure);
    assertEquals(failure, assertThrows(EconomicFailure.class, () -> executor.begin(operation, Duration.ofSeconds(30))));
    assertEquals(1, registry.get("llm.gateway.economy.rejections").tag("command", "RESERVE")
        .tag("reason", "PERSISTENCE_UNAVAILABLE").counter().count());
    verify(ledger, times(1)).reserve(eq(operation), any());
    verifyNoInteractions(physical);
    assertEquals(0, calls.get());
  }

  @Test
  void staleAuthorizationIsMeasuredBeforeAnyPhysicalCall() {
    var executor = executor(true, true);
    var session = session(executor);
    var attempt = attempt(1);
    when(ledger.authorize(any(), any())).thenThrow(new EconomicFailure(EconomicFailure.Reason.STALE_CLAIM));
    assertReason(EconomicFailure.Reason.STALE_CLAIM,
        () -> executor.executeProtected(session, attempt, invocation(this::answer, value -> { })));
    assertEquals(1, registry.get("llm.gateway.economy.rejections").tag("command", "AUTHORIZE")
        .tag("reason", "STALE_CLAIM").counter().count());
    verifyNoInteractions(physical);
    assertEquals(0, calls.get());
  }

  @Test
  void uncertainConfirmationIsMeasuredWithoutReleasingOrResending() {
    var executor = executor(true, true);
    var session = session(executor);
    var attempt = attempt(1);
    when(ledger.authorize(any(), any())).thenReturn(true);
    doThrow(new EconomicFailure(EconomicFailure.Reason.PERSISTENCE_UNAVAILABLE)).when(ledger).confirm(any(), any());
    assertReason(EconomicFailure.Reason.PERSISTENCE_UNAVAILABLE,
        () -> executor.executeProtected(session, attempt, invocation(this::answer, value -> { })));
    assertEquals(1, calls.get());
    verify(physical).record(eq(attempt.id()), argThat(value -> value.usage().inputTokens() == 7));
    verify(ledger, times(1)).confirm(any(), any());
    verify(ledger, never()).release(any());
    assertEquals(1, registry.get("llm.gateway.economy.rejections").tag("command", "CONFIRM")
        .tag("reason", "PERSISTENCE_UNAVAILABLE").counter().count());
    assertTrue(registry.getMeters().stream().flatMap(meter -> meter.getId().getTags().stream())
        .allMatch(tag -> !tag.getValue().contains(course.toString())));
  }

  @Test
  void observedPreparationRejectionIsMeasuredWithoutTouchingLedger() {
    var executor = executor(true, false);
    when(physical.prepare(any())).thenThrow(new EconomicFailure(EconomicFailure.Reason.IDEMPOTENCY_CONFLICT));
    assertReason(EconomicFailure.Reason.IDEMPOTENCY_CONFLICT,
        () -> executor.executeObserved(request(), invocation(this::answer, value -> { })));
    assertEquals(1, registry.get("llm.gateway.economy.rejections").tag("command", "PREPARE")
        .tag("reason", "IDEMPOTENCY_CONFLICT").counter().count());
    verifyNoInteractions(ledger);
    verify(physical, never()).record(any(), any());
    assertEquals(0, calls.get());
  }

  private GatewayEconomicExecutor executor(boolean observation, boolean charging) {
    return new GatewayEconomicExecutor(ledger, physical, telemetry, observation, charging);
  }

  private GatewayEconomicExecutor.Session session(GatewayEconomicExecutor executor) {
    var operation = command();
    UUID id = UUID.randomUUID();
    var reservation = new EconomicLedgerPort.Reservation(id, ReservationState.HELD,
        new EconomicClaim(id, UUID.randomUUID(), 1), Instant.now().plusSeconds(30));
    when(ledger.reserve(eq(operation), any())).thenReturn(reservation);
    return executor.begin(operation, Duration.ofSeconds(30));
  }

  private LogicalOperation command() {
    return new LogicalOperation(new LogicalOperation.Key("trusted", "synthetic", UUID.randomUUID(), "a".repeat(64)),
        new EconomicAccount(EconomicAccount.Kind.STUDENT, course, student),
        new LogicalOperation.Terms(ModelFunction.TUTOR, "synthetic-v1", BigDecimal.ONE),
        new LogicalOperation.Trace("synthetic-request", "synthetic-trace"),
        new AiCallAttribution(AiCallDomain.TUTOR, course, student));
  }

  private EconomicLedgerPort.Attempt attempt(int ordinal) {
    return new EconomicLedgerPort.Attempt(UUID.randomUUID(), ordinal,
        new EconomicLedgerPort.Target("fake-" + ordinal, "synthetic-model", null),
        new PriceSnapshot(BigDecimal.ONE, BigDecimal.ONE, "synthetic-v1", Instant.EPOCH));
  }

  private PhysicalAttemptPort.Request request() {
    return new PhysicalAttemptPort.Request(new PhysicalAttemptPort.Operation(UUID.randomUUID(), ModelFunction.TUTOR,
        AiCallAttribution.NONE, new LogicalOperation.Trace("request", "trace")), attempt(1), Instant.now().plusSeconds(30));
  }

  private EconomicInvocation<String> invocation(Supplier<String> callback, Consumer<String> validator) {
    return new EconomicInvocation<>(new EconomicInvocation.Callbacks<>(() -> { }, callback,
        value -> new TokenUsage(7, 3, TokenUsage.Quality.REPORTED), validator),
        () -> timeAvailable.get() ? Duration.ofSeconds(1) : Duration.ZERO);
  }

  private String answer() {
    calls.incrementAndGet();
    return "synthetic-answer";
  }

  private static void assertReason(EconomicFailure.Reason reason, org.junit.jupiter.api.function.Executable action) {
    assertEquals(reason, assertThrows(EconomicFailure.class, action).reason());
  }
}
