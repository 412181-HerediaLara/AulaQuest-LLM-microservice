package ar.edu.utn.frc.tup.piv.llm.domain.ai.economy;

import java.math.BigDecimal;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PhysicalEvidenceRefinementTest {

  @Test
  void timeoutFollowedByMissingUsageDoesNotEraseKnownTokensOrCost() {
    var known = new PhysicalEvidence(PhysicalEvidence.Outcome.TIMEOUT,
        new TokenUsage(7, 3, TokenUsage.Quality.REPORTED), 10);
    var later = new PhysicalEvidence(PhysicalEvidence.Outcome.TIMEOUT, TokenUsage.unknown(), 20);
    var refined = known.refine(later);
    assertEquals(known.usage(), refined.usage());
    assertEquals(new BigDecimal("0.01000000"),
        refined.cost(new PriceSnapshot(BigDecimal.ONE, BigDecimal.ONE, "synthetic", Instant.EPOCH)));
    assertEquals(refined, refined.refine(later));
  }

  @Test
  void reportedUsageImprovesEstimatedEvidenceWithoutChangingLogicalOutcome() {
    var estimated = new PhysicalEvidence(PhysicalEvidence.Outcome.VALID,
        new TokenUsage(20, 10, TokenUsage.Quality.ESTIMATED), 10);
    var actual = new PhysicalEvidence(PhysicalEvidence.Outcome.VALID,
        new TokenUsage(7, 3, TokenUsage.Quality.REPORTED), 10);
    assertEquals(actual, estimated.refine(actual));
    assertEquals(actual, actual.refine(estimated));
    assertEquals(actual, actual.refine(actual));
  }

  @Test
  void partialReportedFactsCombineAndContradictoryReportedFactsAreRejected() {
    var input = new TokenUsage(7, null, TokenUsage.Quality.REPORTED);
    var output = new TokenUsage(null, 3, TokenUsage.Quality.REPORTED);
    var full = new TokenUsage(7, 3, TokenUsage.Quality.REPORTED);
    assertEquals(full, input.refine(output));
    assertEquals(full, output.refine(input));
    assertEquals(full, full.refine(TokenUsage.unknown()));
    assertEquals(full, TokenUsage.unknown().refine(full));
    assertThrows(EconomicFailure.class, () -> full.refine(new TokenUsage(8, 3, TokenUsage.Quality.REPORTED)));
    assertThrows(EconomicFailure.class, () -> full.refine(new TokenUsage(7, 4, TokenUsage.Quality.REPORTED)));
  }

  @Test
  void lateKnownOutcomeSupersedesUncertaintyButCannotContradictFinalOutcome() {
    var unknown = new PhysicalEvidence(PhysicalEvidence.Outcome.UNKNOWN, TokenUsage.unknown(), 0);
    var timeout = new PhysicalEvidence(PhysicalEvidence.Outcome.TIMEOUT, TokenUsage.unknown(), 1);
    var valid = new PhysicalEvidence(PhysicalEvidence.Outcome.VALID,
        new TokenUsage(7, 3, TokenUsage.Quality.REPORTED), 10);
    assertEquals(valid, unknown.refine(valid));
    assertEquals(valid, timeout.refine(valid));
    assertEquals(valid, valid.refine(timeout));
    assertEquals(timeout, timeout.refine(unknown));
    assertEquals(timeout, unknown.refine(timeout));
    assertThrows(EconomicFailure.class,
        () -> valid.refine(new PhysicalEvidence(PhysicalEvidence.Outcome.INVALID, valid.usage(), 10)));
  }

}
