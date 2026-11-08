package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import static ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction.TUTOR;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.AiDailyUsage;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GatewayBudgetPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GatewayBudgetPort.BudgetPolicyLimits;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.BudgetExceededException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Bordes temporales y cambios de política durante solicitudes del tutor. */
class GatewayTutorBudgetLifecycleTest {
  private final AdjustableClock clock = new AdjustableClock();
  private final GatewayBudgetPort policies = mock(GatewayBudgetPort.class);
  private final OrganizationScopeContext organizations = new OrganizationScopeContext();
  private final GatewayBudget budget = new GatewayBudget(clock, organizations, policies);

  @Test
  void theExactUtcBoundaryStartsANewPeriod() {
    policy(1, 100, "1");
    budget.record(TUTOR, BigDecimal.ONE, 100);
    assertThatThrownBy(() -> budget.admit(TUTOR)).isInstanceOf(BudgetExceededException.class);

    clock.advance(Duration.ofSeconds(1));

    assertThat(budget.snapshot(TUTOR).period()).isEqualTo(LocalDate.of(2031, 3, 11));
    assertThat(budget.snapshot(TUTOR).calls()).isZero();
    assertThat(budget.snapshot(TUTOR).costUsd()).isEqualByComparingTo("0");
    budget.admit(TUTOR).close();
  }

  @Test
  void closingYesterdayPermitCannotReleaseTodaysPermit() {
    policy(1, 100, "1");
    var yesterday = budget.admit(TUTOR);
    clock.advance(Duration.ofSeconds(1));
    try (var today = budget.admit(TUTOR)) {
      yesterday.close();

      assertThatThrownBy(() -> budget.admit(TUTOR)).isInstanceOf(BudgetExceededException.class);
    }
    budget.admit(TUTOR).close();
  }

  @Test
  void multipleMidnightsDoNotBringBackAnOldReservation() {
    policy(1, 100, "1");
    var old = budget.admit(TUTOR);
    clock.advance(Duration.ofDays(3));
    try (var current = budget.admit(TUTOR)) {
      old.close();
      old.close();

      assertThatThrownBy(() -> budget.admit(TUTOR)).isInstanceOf(BudgetExceededException.class);
    }
  }

  @Test
  void anOpenCallDoesNotCarryItsTokensIntoTheNewDayBeforeReturning() {
    policy(2, 10, "1");
    var prior = budget.admit(TUTOR);
    clock.advance(Duration.ofSeconds(1));
    prior.close();

    try (var current = budget.admit(TUTOR)) {
      budget.record(TUTOR, BigDecimal.ZERO, 10);
    }
    assertThat(budget.snapshot(TUTOR).calls()).isEqualTo(1);
    assertThatThrownBy(() -> budget.admit(TUTOR)).isInstanceOf(BudgetExceededException.class);
  }

  @Test
  void increasingTheLimitWhileAPermitIsOpenAllowsOnlyTheNewCapacity() {
    policy(1, 100, "1");
    try (var first = budget.admit(TUTOR)) {
      policy(2, 100, "1");
      try (var second = budget.admit(TUTOR)) {
        assertThatThrownBy(() -> budget.admit(TUTOR)).isInstanceOf(BudgetExceededException.class);
      }
    }
  }

  @Test
  void decreasingTheLimitDoesNotCancelWorkButDeniesNewAdmissions() {
    policy(2, 100, "1");
    try (var first = budget.admit(TUTOR)) {
      policy(0, 100, "1");
      budget.record(TUTOR, new BigDecimal("0.01"), 5);

      assertThat(budget.snapshot(TUTOR).calls()).isEqualTo(1);
      assertThatThrownBy(() -> budget.admit(TUTOR)).isInstanceOf(BudgetExceededException.class);
    }
    assertThatThrownBy(() -> budget.admit(TUTOR)).isInstanceOf(BudgetExceededException.class);
  }

  @Test
  void increasingTokenAllowanceKeepsPreviousUsageInsteadOfResettingIt() {
    policy(20, 10, "1");
    budget.record(TUTOR, BigDecimal.ZERO, 10);
    policy(20, 11, "1");

    try (var permit = budget.admit(TUTOR)) {
      budget.record(TUTOR, BigDecimal.ZERO, 1);
    }
    assertThatThrownBy(() -> budget.admit(TUTOR)).isInstanceOf(BudgetExceededException.class);
  }

  @Test
  void theLastFractionOfCostRemainsUsableUntilItIsConsumed() {
    policy(20, 100, "0.000000002");
    budget.record(TUTOR, new BigDecimal("0.000000001"), 1);

    try (var permit = budget.admit(TUTOR)) {
      budget.record(TUTOR, new BigDecimal("0.000000001"), 1);
    }
    assertThat(budget.snapshot(TUTOR).costUsd()).isEqualByComparingTo("0.000000002");
    assertThatThrownBy(() -> budget.admit(TUTOR)).isInstanceOf(BudgetExceededException.class);
  }

  @Test
  void theGatewayFallsBackToConfiguredLimitsWhenNoPolicyExists() {
    when(policies.currentLimits(TUTOR)).thenReturn(Optional.empty());
    budget.setLimit(TUTOR, new GatewayBudget.Limit(1, BigDecimal.TEN));
    budget.record(TUTOR, BigDecimal.ZERO, 1);

    assertThat(budget.snapshot(TUTOR).limit().maxCalls()).isEqualTo(1);
    assertThatThrownBy(() -> budget.admit(TUTOR)).isInstanceOf(BudgetExceededException.class);
  }

  @Test
  void aRestoredMaximumCallCountCannotOverflowWhenComparedWithTheLimit() {
    policy(Long.MAX_VALUE, Long.MAX_VALUE, "10");
    budget.restore(List.of(new AiDailyUsage(TUTOR, Integer.MAX_VALUE, BigDecimal.ZERO)));

    assertThat(budget.snapshot(TUTOR).limit().maxCalls()).isEqualTo(Integer.MAX_VALUE);
    assertThatThrownBy(() -> budget.admit(TUTOR)).isInstanceOf(BudgetExceededException.class);
  }

  @Test
  void aZeroTokenPolicyRejectsBeforeTheFirstCall() {
    policy(100, 0, "10");

    assertThatThrownBy(() -> budget.admit(TUTOR)).isInstanceOf(BudgetExceededException.class);
    assertThat(budget.snapshot(TUTOR).calls()).isZero();
  }

  @Test
  void aZeroCostPolicyRejectsBeforeTheFirstCall() {
    policy(100, 100, "0");

    assertThatThrownBy(() -> budget.admit(TUTOR)).isInstanceOf(BudgetExceededException.class);
    assertThat(budget.snapshot(TUTOR).costUsd()).isEqualByComparingTo("0");
  }

  @Test
  void otherFunctionsAreNotChargedAgainstTutorTokens() {
    policy(100, 10, "10");
    budget.record(ModelFunction.EVALUATOR, BigDecimal.ZERO, 5000);

    assertThatCode(() -> budget.admit(TUTOR).close()).doesNotThrowAnyException();
    assertThat(budget.snapshot(TUTOR).calls()).isZero();
    assertThat(budget.snapshot(ModelFunction.EVALUATOR).calls()).isEqualTo(1);
  }

  @Test
  void anEmptyRestoreClearsUsageInEveryOrganization() {
    policy(1, 10, "1");
    UUID organization = UUID.randomUUID();
    budget.restore(List.of(new AiDailyUsage(TUTOR, 1, BigDecimal.ONE, 10, organization)));
    budget.restore(List.of());

    try (var binding = organizations.bindOrganization(organization)) {
      assertThat(budget.snapshot(TUTOR).calls()).isZero();
      assertThatCode(() -> budget.admit(TUTOR).close()).doesNotThrowAnyException();
    }
  }

  private void policy(long calls, long tokens, String cost) {
    when(policies.currentLimits(TUTOR)).thenReturn(
        Optional.of(new BudgetPolicyLimits(calls, tokens, new BigDecimal(cost))));
  }

  private static final class AdjustableClock extends Clock {
    private Instant now = Instant.parse("2031-03-10T23:59:59Z");

    void advance(Duration duration) {
      now = now.plus(duration);
    }

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return now;
    }
  }
}
