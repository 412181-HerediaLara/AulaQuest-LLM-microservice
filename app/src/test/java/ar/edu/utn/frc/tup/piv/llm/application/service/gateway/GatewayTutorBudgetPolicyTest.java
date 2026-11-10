package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import static ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction.TUTOR;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.AiDailyUsage;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GatewayBudgetPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GatewayBudgetPort.BudgetPolicyLimits;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.BudgetExceededException;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class GatewayTutorBudgetPolicyTest {
  private final GatewayBudgetPort policies = mock(GatewayBudgetPort.class);
  private final GatewayBudget budget = new GatewayBudget(Clock.systemUTC(), policies);

  @Test
  void loweredPolicyAppliesToUsageAlreadyRecordedDuringTheDay() {
    budget.record(TUTOR, BigDecimal.ZERO, 50);
    currentLimits(1, 1000, BigDecimal.TEN);

    assertThat(budget.snapshot(TUTOR).limit().maxCalls()).isEqualTo(1);
    assertThatThrownBy(() -> budget.admit(TUTOR)).isInstanceOf(BudgetExceededException.class);

    currentLimits(2, 1000, BigDecimal.TEN);
    try (var permit = budget.admit(TUTOR)) {
      budget.record(TUTOR, BigDecimal.ZERO, 25);
    }
    assertThat(budget.snapshot(TUTOR).calls()).isEqualTo(2);
    assertThatThrownBy(() -> budget.admit(TUTOR)).isInstanceOf(BudgetExceededException.class);
  }

  @Test
  void parallelCallerCannotUseTheLastSlotWhileItIsHeld() throws Exception {
    currentLimits(1, 1000, BigDecimal.TEN);
    try (var executor = Executors.newSingleThreadExecutor();
        var permit = budget.admit(TUTOR)) {
      var result = executor.submit(() -> {
        assertThatThrownBy(() -> budget.admit(TUTOR)).isInstanceOf(BudgetExceededException.class);
      });
      result.get(3, TimeUnit.SECONDS);
    }

    // La llamada admitida falló sin consumo; se libera su lugar.
    try (var permit = budget.admit(TUTOR)) {
      budget.record(TUTOR, BigDecimal.ZERO, 12);
    }
    assertThatThrownBy(() -> budget.admit(TUTOR)).isInstanceOf(BudgetExceededException.class);
  }

  @Test
  void persistedTokensAreEnforcedAfterRestart() {
    currentLimits(20, 180, BigDecimal.TEN);
    budget.restore(List.of(new AiDailyUsage(TUTOR, 2, BigDecimal.ZERO, 180)));

    assertThat(budget.snapshot(TUTOR).calls()).isEqualTo(2);
    assertThatThrownBy(() -> budget.admit(TUTOR)).isInstanceOf(BudgetExceededException.class);
  }

  @Test
  void persistedCostIsEnforcedAfterRestart() {
    var cost = new BigDecimal("0.01");
    currentLimits(20, 1000, cost);
    budget.restore(List.of(new AiDailyUsage(TUTOR, 1, cost, 23)));

    assertThat(budget.snapshot(TUTOR).limit().maxCostUsd()).isEqualByComparingTo(cost);
    assertThatThrownBy(() -> budget.admit(TUTOR)).isInstanceOf(BudgetExceededException.class);
  }

  @Test
  void zeroCallPolicyClosesTheTutorBeforeAnyInvocation() {
    currentLimits(0, 1000, BigDecimal.TEN);

    assertThatThrownBy(() -> budget.admit(TUTOR)).isInstanceOf(BudgetExceededException.class);
    assertThat(budget.snapshot(TUTOR).calls()).isZero();
  }

  private void currentLimits(long calls, long tokens, BigDecimal cost) {
    when(policies.currentLimits(TUTOR)).thenReturn(Optional.of(new BudgetPolicyLimits(calls, tokens, cost)));
  }
}
