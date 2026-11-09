package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.model.AiDailyUsage;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.BudgetExceededException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.math.BigDecimal;
import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** M7: each organization has its own daily cap per function. */
class GatewayBudgetOrganizationTest {
  private final OrganizationScopeContext organizations = new OrganizationScopeContext();
  private final GatewayBudget budget = new GatewayBudget(Clock.systemUTC(), organizations);
  private final UUID tup = UUID.randomUUID();
  private final UUID ubp = UUID.randomUUID();

  @Test
  void exhaustingOneOrganizationLeavesTheOtherUntouched() {
    budget.setLimit(ModelFunction.TUTOR, new GatewayBudget.Limit(2, BigDecimal.TEN));
    in(ubp, () -> {
      budget.record(ModelFunction.TUTOR, BigDecimal.ZERO);
      budget.record(ModelFunction.TUTOR, BigDecimal.ZERO);
      assertThatThrownBy(() -> budget.check(ModelFunction.TUTOR)).isInstanceOf(BudgetExceededException.class);
    });

    in(tup, () -> {
      assertThatCode(() -> budget.check(ModelFunction.TUTOR)).doesNotThrowAnyException();
      assertThat(budget.snapshot(ModelFunction.TUTOR).calls()).isZero();
    });
  }

  @Test
  void restoredUsageGoesBackToEachOrganization() {
    budget.restore(List.of(new AiDailyUsage(ModelFunction.TUTOR, 7, BigDecimal.ONE, ubp)));

    in(ubp, () -> assertThat(budget.snapshot(ModelFunction.TUTOR).calls()).isEqualTo(7));
    in(tup, () -> assertThat(budget.snapshot(ModelFunction.TUTOR).calls()).isZero());
  }

  private void in(UUID organization, Runnable check) {
    try (var ignored = organizations.bindOrganization(organization)) {
      check.run();
    }
  }
}
