package ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.EconomicLedgerPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.*;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class GatewayLogicalSessionTest {
  private final EconomicLedgerPort ledger = mock(EconomicLedgerPort.class);
  private final EconomicTelemetry telemetry = new EconomicTelemetry(new SimpleMeterRegistry());
  private final UUID course = UUID.randomUUID();
  private final UUID student = UUID.randomUUID();
  private final UUID id = UUID.randomUUID();
  private final EconomicClaim claim = new EconomicClaim(id, UUID.randomUUID(), 1);

  @Test
  void releaseFailurePreservesTheOriginalErrorAndRestoresScopes() {
    var failure = new IllegalStateException("original");
    var release = new EconomicFailure(EconomicFailure.Reason.PERSISTENCE_UNAVAILABLE);
    doThrow(release).when(ledger).release(claim);
    var core = core(Duration.ofSeconds(1));
    GatewayPhysicalScope.operation(() -> {
      var previous = GatewayPhysicalScope.currentOperation();
      assertSame(failure, assertThrows(IllegalStateException.class,
          () -> core.executeOperation(command(), Duration.ofSeconds(1), () -> { throw failure; })));
      assertSame(previous, GatewayPhysicalScope.currentOperation());
      return null;
    });
    assertArrayEquals(new Throwable[] {release}, failure.getSuppressed());
    verify(ledger).release(claim);
    verify(ledger, never()).confirm(any(), any());
    assertNull(GatewayPhysicalScope.currentOperation());
  }

  @Test
  void uncertaintyAndLostConfirmationAcknowledgementNeverReleaseOrDispatchAgain() {
    var session = session(Duration.ofSeconds(1));
    var attempt = attempt();
    when(ledger.authorize(claim, attempt)).thenReturn(true);
    assertTrue(session.authorize(attempt));
    session.valid(attempt.id());
    var failure = new EconomicFailure(EconomicFailure.Reason.PERSISTENCE_UNAVAILABLE);
    doThrow(failure).when(ledger).confirm(claim, attempt.id());
    assertSame(failure, assertThrows(EconomicFailure.class, session::confirm));
    session.abort(failure);
    assertThrows(EconomicFailure.class, () -> session.authorize(attempt()));
    verify(ledger, never()).release(any());
    verify(ledger).confirm(claim, attempt.id());
  }

  @Test
  void expiredSessionRejectsConfirmationAndLateAuthorizationWithoutReleasingExposure() {
    var session = session(Duration.ZERO);
    assertThrows(EconomicFailure.class, () -> session.authorize(attempt()));
    assertThrows(EconomicFailure.class, session::confirm);
    verify(ledger, never()).authorize(any(), any());
    var fresh = session(Duration.ofSeconds(1));
    when(ledger.authorize(any(), any())).thenReturn(true);
    assertTrue(fresh.authorize(attempt()));
    fresh.abort(new IllegalStateException("timeout"));
    fresh.valid(UUID.randomUUID());
    assertThrows(EconomicFailure.class, fresh::confirm);
    verify(ledger, never()).release(any());
  }

  @Test
  void missingWinnerOrReplayNeverAllowsAnotherProvider() {
    var session = session(Duration.ofSeconds(1));
    assertThrows(EconomicFailure.class, session::confirm);
    when(ledger.reserve(any(), any())).thenReturn(
        new EconomicLedgerPort.Reservation(id, ReservationState.CONFIRMED, null, Instant.now()));
    assertThrows(EconomicFailure.class, () -> new GatewayEconomicExecutor(ledger, mock(
        ar.edu.utn.frc.tup.piv.llm.application.port.out.PhysicalAttemptPort.class), telemetry, true, true)
        .executeOperation(command(), Duration.ofSeconds(1), () -> fail("replay")));
    verify(ledger, never()).authorize(any(), any());
  }

  private GatewayLogicalSession session(Duration timeout) {
    return new GatewayLogicalSession(ledger, core(timeout).begin(command(), Duration.ofSeconds(1)), telemetry, timeout);
  }

  @Test
  void logicalTimeoutCannotBeSilentlyTruncatedToTheLeaseAndIncludesAClosingMargin() {
    var core = core(Duration.ofSeconds(1));
    assertThrows(EconomicFailure.class, () -> core.executeOperation(command(), Duration.ofMinutes(6), () -> fail()));
    verify(ledger, never()).reserve(any(), any());
    assertThrows(EconomicFailure.class, () -> core.executeOperation(command(), Duration.ZERO, () -> fail()));
    assertThrows(EconomicFailure.class, () -> core.executeOperation(command(), Duration.ofMillis(-1), () -> fail()));
    assertThrows(EconomicFailure.class, () -> core.executeOperation(command(), null, () -> fail()));
    assertThrows(EconomicFailure.class, () -> core.executeOperation(command(), Duration.ofSeconds(10), () -> "no evidence"));
    verify(ledger).reserve(any(), eq(Duration.ofSeconds(15)));
  }

  @Test
  void actualExpiredLeaseFencesTheSessionEvenWhenItsMonotonicTimeoutHasNotElapsed() {
    var core = core(Duration.ofSeconds(10));
    when(ledger.reserve(any(), any())).thenReturn(
        new EconomicLedgerPort.Reservation(id, ReservationState.HELD, claim, Instant.EPOCH));
    var session = new GatewayLogicalSession(ledger, core.begin(command(), Duration.ofSeconds(10)), telemetry,
        Duration.ofSeconds(10));
    assertThrows(EconomicFailure.class, () -> session.authorize(attempt()));
    verify(ledger, never()).authorize(any(), any());
  }

  @Test
  void successfulBodyWithoutValidatedWinnerRetainsExposureAndNeverConfirms() {
    var core = core(Duration.ofSeconds(1));
    when(ledger.authorize(any(), any())).thenReturn(true);
    assertThrows(EconomicFailure.class, () -> core.executeOperation(command(), Duration.ofSeconds(1), () -> {
      GatewayPhysicalScope.currentOperation().logical().authorize(attempt());
      return "successful body but UNKNOWN evidence";
    }));
    verify(ledger, never()).confirm(any(), any());
    verify(ledger, never()).release(any());
  }

  private GatewayEconomicExecutor core(Duration timeout) {
    when(ledger.reserve(any(), any())).thenReturn(
        new EconomicLedgerPort.Reservation(id, ReservationState.HELD, claim, Instant.now().plusSeconds(10)));
    return new GatewayEconomicExecutor(ledger, mock(
        ar.edu.utn.frc.tup.piv.llm.application.port.out.PhysicalAttemptPort.class), telemetry, true, true);
  }

  private LogicalOperation command() {
    return new LogicalOperation(new LogicalOperation.Key("practice", "tutor", id, "a".repeat(64)),
        new EconomicAccount(EconomicAccount.Kind.STUDENT, course, student),
        new LogicalOperation.Terms(ModelFunction.TUTOR, "synthetic", BigDecimal.ONE),
        new LogicalOperation.Trace("request", "trace"), new AiCallAttribution(AiCallDomain.TUTOR, course, student));
  }

  private EconomicLedgerPort.Attempt attempt() {
    return new EconomicLedgerPort.Attempt(UUID.randomUUID(), 1,
        new EconomicLedgerPort.Target("synthetic", "model", null), null);
  }
}
