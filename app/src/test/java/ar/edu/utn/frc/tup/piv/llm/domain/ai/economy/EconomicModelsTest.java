package ar.edu.utn.frc.tup.piv.llm.domain.ai.economy;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EconomicLedgerPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PhysicalAttemptPort;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class EconomicModelsTest {
  private final UUID course = UUID.randomUUID();
  private final UUID student = UUID.randomUUID();

  @Test
  void separatesStudentAndCourseIdentityAndRejectsAmbiguousAccounts() {
    var first = new EconomicAccount(EconomicAccount.Kind.STUDENT, course, student);
    assertEquals(first.id(), new EconomicAccount(EconomicAccount.Kind.STUDENT, course, student).id());
    assertNotEquals(first.id(), new EconomicAccount(EconomicAccount.Kind.COURSE, course, null).id());
    assertThrows(IllegalArgumentException.class, () -> new EconomicAccount(EconomicAccount.Kind.COURSE, course, student));
    assertThrows(IllegalArgumentException.class, () -> new EconomicAccount(EconomicAccount.Kind.STUDENT, course, null));
    assertThrows(NullPointerException.class, () -> new EconomicAccount(null, course, null));
    assertThrows(NullPointerException.class, () -> new EconomicAccount(EconomicAccount.Kind.COURSE, null, null));
  }

  @Test
  void neverConvertsMissingUsageOrPriceIntoKnownZero() {
    var price = new PriceSnapshot(new BigDecimal("0.25"), new BigDecimal("0.50"), "synthetic-v1", Instant.EPOCH);
    assertEquals(new BigDecimal("0.75000000"), price.cost(new TokenUsage(1000, 1000, TokenUsage.Quality.REPORTED)));
    assertEquals(new BigDecimal("0.00000000"), price.cost(new TokenUsage(0, 0, TokenUsage.Quality.REPORTED)));
    assertNull(price.cost(TokenUsage.unknown()));
    var observed = new PhysicalEvidence(PhysicalEvidence.Outcome.INVALID, TokenUsage.unknown(), 12);
    assertNull(observed.cost(price));
    assertNull(observed.cost(null));
    assertEquals(TokenUsage.Quality.UNKNOWN, observed.usage().quality());
    assertThrows(IllegalArgumentException.class, () -> new TokenUsage(0, 0, TokenUsage.Quality.UNKNOWN));
    assertNull(new PriceSnapshot(BigDecimal.ONE, BigDecimal.ONE, "test", Instant.EPOCH)
        .cost(new TokenUsage(null, 1, TokenUsage.Quality.REPORTED)));
    assertThrows(IllegalArgumentException.class, () -> new TokenUsage(1, -1, TokenUsage.Quality.ESTIMATED));
    assertThrows(IllegalArgumentException.class, () -> new TokenUsage(-1, 1, TokenUsage.Quality.REPORTED));
    assertNull(new TokenUsage(1, null, TokenUsage.Quality.ESTIMATED).outputTokens());
    assertThrows(NullPointerException.class, () -> new TokenUsage(1, 1, null));
    assertThrows(IllegalArgumentException.class, () -> new PhysicalEvidence(PhysicalEvidence.Outcome.FAILED, TokenUsage.unknown(), -1));
  }

  @Test
  void rejectsInvalidPricesAndRoundsOnlyTheFinalCost() {
    var price = new PriceSnapshot(BigDecimal.ONE, BigDecimal.ZERO, "synthetic", Instant.EPOCH);
    assertEquals(new BigDecimal("0.00100000"), price.cost(new TokenUsage(1, 0, TokenUsage.Quality.ESTIMATED)));
    for (BigDecimal invalid : new BigDecimal[] {new BigDecimal("-1"), new BigDecimal("0.0000001"), new BigDecimal("1000000")}) {
      assertThrows(IllegalArgumentException.class, () -> new PriceSnapshot(invalid, BigDecimal.ONE, "test", Instant.EPOCH));
      assertThrows(IllegalArgumentException.class, () -> new PriceSnapshot(BigDecimal.ONE, invalid, "test", Instant.EPOCH));
    }
  }

  @Test
  void requiresExplicitConfigurationAndCoherentAttribution() {
    var key = new LogicalOperation.Key("trusted-service", "synthetic-op", UUID.randomUUID(), "a".repeat(64));
    var trace = new LogicalOperation.Trace("synthetic-request", "00-" + "a".repeat(32) + "-" + "b".repeat(16) + "-01");
    var account = new EconomicAccount(EconomicAccount.Kind.STUDENT, course, student);
    var attribution = new AiCallAttribution(AiCallDomain.TUTOR, course, student);
    var valid = new LogicalOperation(key, account, new LogicalOperation.Terms(ModelFunction.TUTOR, "synthetic-v1", BigDecimal.ONE), trace, attribution);
    assertEquals(key, valid.key());
    for (BigDecimal invalid : new BigDecimal[] {BigDecimal.ZERO, new BigDecimal("-1"), new BigDecimal("0.00001"),
        new BigDecimal("100000000")}) {
      assertThrows(IllegalArgumentException.class,
          () -> new LogicalOperation(key, account, new LogicalOperation.Terms(ModelFunction.TUTOR, "test", invalid), trace, attribution));
    }
    assertThrows(IllegalArgumentException.class,
        () -> new LogicalOperation(key, account, new LogicalOperation.Terms(ModelFunction.TUTOR, "test", BigDecimal.ONE), trace, AiCallAttribution.NONE));
    assertThrows(IllegalArgumentException.class, () -> new LogicalOperation.Key("service", "op", UUID.randomUUID(), "raw-prompt"));
    assertThrows(IllegalArgumentException.class, () -> new LogicalOperation.Key(" ", "op", UUID.randomUUID(), "a".repeat(64)));
    assertThrows(IllegalArgumentException.class, () -> new LogicalOperation.Trace("bad\nrequest", "trace"));
    assertEquals("a".repeat(200), new LogicalOperation.Trace("a".repeat(200), "trace").requestId());
    assertThrows(IllegalArgumentException.class, () -> new LogicalOperation.Trace("a".repeat(201), "trace"));
  }

  @Test
  void resolvingUnknownPriceRequiresAnExplicitAuditReference() {
    var snapshot = new PriceSnapshot(BigDecimal.ONE, BigDecimal.ONE, "synthetic", Instant.EPOCH);
    UUID attemptId = UUID.randomUUID();
    assertEquals("synthetic-invoice", new PhysicalAttemptPort.PriceResolution(attemptId, snapshot, "synthetic-invoice")
        .evidenceReference());
    assertThrows(IllegalArgumentException.class, () -> new PhysicalAttemptPort.PriceResolution(attemptId, snapshot, ""));
    assertThrows(IllegalArgumentException.class, () -> new PhysicalAttemptPort.PriceResolution(attemptId, snapshot, "bad\nreference"));
    assertThrows(IllegalArgumentException.class,
        () -> new PhysicalAttemptPort.PriceResolution(attemptId, snapshot, "a".repeat(129)));
    assertThrows(NullPointerException.class, () -> new PhysicalAttemptPort.PriceResolution(attemptId, null, "synthetic"));
  }

  @Test
  void historicalOpeningMatchesStorageBoundsAndRejectsControlCharacters() {
    var account = new EconomicAccount(EconomicAccount.Kind.STUDENT, course, UUID.randomUUID());
    var valid = new EconomicLedgerPort.AccountOpening(account, Instant.EPOCH, new BigDecimal("99999999.9999"), "synthetic");
    assertEquals(new BigDecimal("99999999.9999"), valid.historicalDebitUsd());
    assertThrows(IllegalArgumentException.class,
        () -> new EconomicLedgerPort.AccountOpening(account, Instant.EPOCH, new BigDecimal("100000000"), "synthetic"));
    assertThrows(IllegalArgumentException.class,
        () -> new EconomicLedgerPort.AccountOpening(account, Instant.EPOCH, new BigDecimal("0.00001"), "synthetic"));
    assertThrows(IllegalArgumentException.class,
        () -> new EconomicLedgerPort.AccountOpening(account, Instant.EPOCH, BigDecimal.ZERO, "bad\nreference"));
  }

  @Test
  void protectsCapabilitiesAndInternalCommands() {
    var claim = new EconomicClaim(UUID.randomUUID(), UUID.randomUUID(), 1);
    assertFalse(claim.toString().contains(claim.token().toString()));
    assertThrows(IllegalArgumentException.class, () -> new EconomicClaim(UUID.randomUUID(), UUID.randomUUID(), 0));
    for (ReservationState state : ReservationState.values()) {
      assertEquals(state != ReservationState.RELEASED, state.debitsAvailable());
    }
    var failure = new EconomicFailure(EconomicFailure.Reason.STALE_CLAIM);
    assertEquals(EconomicFailure.Reason.STALE_CLAIM, failure.reason());
    assertEquals("STALE_CLAIM", failure.getMessage());
    var target = new EconomicLedgerPort.Target("fake", "model", null);
    assertThrows(IllegalArgumentException.class, () -> new EconomicLedgerPort.Attempt(UUID.randomUUID(), 0, target, null));
    assertThrows(IllegalArgumentException.class, () -> new EconomicLedgerPort.Target("", "model", null));
    assertThrows(IllegalArgumentException.class, () -> new EconomicLedgerPort.Target("fake", "", null));
    var account = new EconomicAccount(EconomicAccount.Kind.COURSE, course, null);
    assertThrows(IllegalArgumentException.class,
        () -> new EconomicLedgerPort.AccountOpening(account, Instant.EPOCH, new BigDecimal("-1"), "test"));
    assertThrows(IllegalArgumentException.class,
        () -> new EconomicLedgerPort.AccountOpening(account, Instant.EPOCH, BigDecimal.ZERO, ""));
  }
}
