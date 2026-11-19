package ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.credits;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.credits.CosmeticCreditFold.Inflow;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.credits.CosmeticCreditFold.Result;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.credits.CosmeticCreditFold.Usage;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class CosmeticCreditFoldTest {
  /** 1 USD = 100.000 créditos. */
  private static final BigDecimal FACTOR = new BigDecimal("100000");
  private static final Instant T0 = Instant.parse("2026-11-19T12:00:00Z");

  @Test
  void theAgreedExampleCountsDownToZeroPausesAndResumesAfterATopUp() {
    var inflows = new ArrayList<Inflow>();
    var usages = new ArrayList<Usage>();
    inflows.add(inflow("assign", 0, 10_000, "PROFESSOR_ASSIGNMENT"));
    usages.add(usage("u1", 1, 2_000, "tutor"));
    usages.add(usage("u2", 2, 3_000, "tutor"));
    usages.add(usage("u3", 3, 2_000, "assistant"));
    Result partial = CosmeticCreditFold.fold(inflows, usages);
    assertThat(credits(partial.availableUsd())).isEqualTo(3_000);

    usages.add(usage("u4", 4, 4_000, "tutor"));
    usages.add(usage("u5", 5, 1_500, "tutor"));
    usages.add(usage("u6", 6, 900, "assistant"));
    Result exhausted = CosmeticCreditFold.fold(inflows, usages);
    assertThat(credits(exhausted.availableUsd())).isZero();
    assertThat(credits(exhausted.usedUsd())).isEqualTo(10_000);
    assertThat(signedCredits(exhausted)).containsExactly(10_000L, -2_000L, -3_000L, -2_000L, -3_000L);
    assertInvariants(exhausted);

    inflows.add(inflow("topup", 7, 5_000, "PROFESSOR_TOP_UP"));
    usages.add(usage("u7", 8, 1_000, "tutor"));
    Result resumed = CosmeticCreditFold.fold(inflows, usages);
    assertThat(signedCredits(resumed)).containsExactly(10_000L, -2_000L, -3_000L, -2_000L, -3_000L, 5_000L, -1_000L);
    assertThat(credits(resumed.availableUsd())).isEqualTo(4_000);
    assertThat(credits(resumed.usedUsd())).isEqualTo(11_000);
    assertThat(credits(resumed.receivedUsd())).isEqualTo(15_000);
    assertThat(resumed.usedByDomain()).containsOnlyKeys("tutor", "assistant");
    assertThat(credits(resumed.usedByDomain().get("tutor"))).isEqualTo(9_000);
    assertThat(credits(resumed.usedByDomain().get("assistant"))).isEqualTo(2_000);
    assertThat(resumed.movements().get(5).isInflow()).isTrue();
    assertThat(resumed.movements().get(6).usage().id()).isEqualTo("u7");
    assertInvariants(resumed);
  }

  @Test
  void aReductionBelowTheBalanceShowsOnlyWhatWasReallyApplied() {
    var result = CosmeticCreditFold.fold(
        List.of(inflow("assign", 0, 10_000, "PROFESSOR_ASSIGNMENT"), inflow("reduce", 2, -5_000, "PROFESSOR_ASSIGNMENT")),
        List.of(usage("u1", 1, 8_000, "tutor")));
    assertThat(credits(result.availableUsd())).isZero();
    assertThat(credits(result.usedUsd())).isEqualTo(8_000);
    assertThat(credits(result.receivedUsd())).isEqualTo(8_000);
    assertThat(signedCredits(result)).containsExactly(10_000L, -8_000L, -2_000L);
    assertInvariants(result);
  }

  @Test
  void aReductionWithZeroBalanceAndFreeUsesProduceNoMovement() {
    var result = CosmeticCreditFold.fold(
        List.of(inflow("assign", 0, 1_000, "PROFESSOR_ASSIGNMENT"), inflow("reduce", 3, -500, "ADMIN_POOL")),
        List.of(usage("u1", 1, 1_000, "tutor"), usage("free", 2, 0, "assistant")));
    assertThat(signedCredits(result)).containsExactly(1_000L, -1_000L);
    assertThat(result.usedByDomain()).containsOnlyKeys("tutor");
    assertInvariants(result);
  }

  @Test
  void anInflowAtTheSameInstantIsAppliedBeforeTheUse() {
    var result = CosmeticCreditFold.fold(List.of(inflow("assign", 1, 2_000, "MARKET_PURCHASE")),
        List.of(usage("u1", 1, 1_500, "tutor")));
    assertThat(signedCredits(result)).containsExactly(2_000L, -1_500L);
    assertThat(credits(result.availableUsd())).isEqualTo(500);
    assertInvariants(result);
  }

  @Test
  void anEmptyHistoryHasNothingToShow() {
    var result = CosmeticCreditFold.fold(List.of(), List.of());
    assertThat(result.availableUsd()).isZero();
    assertThat(result.usedUsd()).isZero();
    assertThat(result.receivedUsd()).isZero();
    assertThat(result.movements()).isEmpty();
    assertThat(result.usedByDomain()).isEmpty();
  }

  @Test
  void eventsRequireIdentityAndAKnownNonNegativeCost() {
    assertThatThrownBy(() -> new Usage("u", T0, new BigDecimal("-0.01"), "tutor", null))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new Usage("u", T0, null, "tutor", null)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new Usage("u", T0, BigDecimal.ONE, null, null)).isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> new Inflow(null, T0, BigDecimal.ONE, "ADMIN_POOL", null))
        .isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> new Inflow("i", T0, null, "ADMIN_POOL", null)).isInstanceOf(NullPointerException.class);
  }

  private static void assertInvariants(Result result) {
    BigDecimal all = result.movements().stream().map(CosmeticCreditFold.Step::appliedUsd)
        .reduce(BigDecimal.ZERO, BigDecimal::add);
    BigDecimal entries = result.movements().stream().filter(CosmeticCreditFold.Step::isInflow)
        .map(CosmeticCreditFold.Step::appliedUsd).reduce(BigDecimal.ZERO, BigDecimal::add);
    BigDecimal usages = result.movements().stream().filter(step -> !step.isInflow())
        .map(CosmeticCreditFold.Step::appliedUsd).reduce(BigDecimal.ZERO, BigDecimal::add);
    BigDecimal byDomain = result.usedByDomain().values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
    assertThat(all).isEqualByComparingTo(result.availableUsd());
    assertThat(entries).isEqualByComparingTo(result.receivedUsd());
    assertThat(usages.negate()).isEqualByComparingTo(result.usedUsd());
    assertThat(byDomain).isEqualByComparingTo(result.usedUsd());
    assertThat(result.receivedUsd()).isEqualByComparingTo(result.availableUsd().add(result.usedUsd()));
    assertThat(result.availableUsd().signum()).isNotNegative();
    assertThat(result.movements()).allSatisfy(step -> assertThat(step.appliedUsd().signum()).isNotZero());
  }

  private static List<Long> signedCredits(Result result) {
    return result.movements().stream().map(step -> credits(step.appliedUsd())).toList();
  }

  private static long credits(BigDecimal usd) {
    return usd.multiply(FACTOR).longValueExact();
  }

  private static Inflow inflow(String id, int minute, long credits, String source) {
    return new Inflow(id, T0.plusSeconds(minute * 60L), usd(credits), source, null);
  }

  private static Usage usage(String id, int minute, long credits, String domain) {
    return new Usage(id, T0.plusSeconds(minute * 60L), usd(credits), domain, null);
  }

  private static BigDecimal usd(long credits) {
    return BigDecimal.valueOf(credits).divide(FACTOR);
  }
}
