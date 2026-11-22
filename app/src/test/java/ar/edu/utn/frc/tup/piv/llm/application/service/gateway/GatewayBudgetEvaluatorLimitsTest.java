package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.BudgetExceededException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.math.BigDecimal;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** El tope diario del evaluador y el de las funciones del equipo se configuran. */
class GatewayBudgetEvaluatorLimitsTest {
  private static GatewayBudgetProperties.Limit limit(int calls, String cost) {
    var limit = new GatewayBudgetProperties.Limit();
    limit.setMaxCalls(calls);
    limit.setMaxCostUsd(new BigDecimal(cost));
    return limit;
  }

  @Test
  void withoutOverrideTheCodeDefaultsAreTheAgreedOnes() {
    var budget = new GatewayBudget(new GatewayBudgetProperties());

    assertThat(budget.snapshot(ModelFunction.EVALUATOR).limit())
        .isEqualTo(new GatewayBudget.Limit(7500, BigDecimal.valueOf(40)));
    assertThat(budget.snapshot(ModelFunction.EVALUATOR_B).limit().maxCalls()).isEqualTo(3000);
    assertThat(budget.snapshot(ModelFunction.EVALUATOR_ARBITER).limit().maxCalls()).isEqualTo(1500);
  }

  @Test
  void theConfiguredLimitReplacesTheEvaluatorDefaultAndIsEnforced() {
    var properties = new GatewayBudgetProperties();
    properties.setLimits(Map.of("evaluator", limit(2, "9")));
    var budget = new GatewayBudget(properties);

    assertThat(budget.snapshot(ModelFunction.EVALUATOR).limit().maxCalls()).isEqualTo(2);
    assertThat(budget.snapshot(ModelFunction.EVALUATOR).limit().maxCostUsd()).isEqualByComparingTo("9");
    budget.record(ModelFunction.EVALUATOR, BigDecimal.ONE);
    budget.record(ModelFunction.EVALUATOR, BigDecimal.ONE);

    assertThatThrownBy(() -> budget.check(ModelFunction.EVALUATOR)).isInstanceOf(BudgetExceededException.class);
  }

  @Test
  void theTeamFunctionsBindAndAreCountedApartFromTheEvaluator() {
    var properties = new GatewayBudgetProperties();
    properties.setLimits(Map.of("evaluator-b", limit(1, "3"), "evaluator-arbiter", limit(4, "1")));
    var budget = new GatewayBudget(properties);

    budget.record(ModelFunction.EVALUATOR_B, BigDecimal.ONE);

    assertThatThrownBy(() -> budget.check(ModelFunction.EVALUATOR_B)).isInstanceOf(BudgetExceededException.class);
    assertThat(budget.snapshot(ModelFunction.EVALUATOR_ARBITER).limit().maxCalls()).isEqualTo(4);
    assertThat(budget.snapshot(ModelFunction.EVALUATOR).calls()).isZero();
    budget.check(ModelFunction.EVALUATOR);
    budget.check(ModelFunction.EVALUATOR_ARBITER);
  }

  @Test
  void theShippedConfigurationDeclaresTheEvaluatorAndTeamBudgets() {
    new ApplicationContextRunner()
        .withInitializer(new ConfigDataApplicationContextInitializer())
        .withUserConfiguration(Config.class)
        .run(context -> {
          var overrides = context.getBean(GatewayBudgetProperties.class).overrides();
          assertThat(overrides.get(ModelFunction.EVALUATOR))
              .isEqualTo(new GatewayBudget.Limit(7500, new BigDecimal("40")));
          assertThat(overrides.get(ModelFunction.EVALUATOR_B))
              .isEqualTo(new GatewayBudget.Limit(3000, new BigDecimal("25")));
          assertThat(overrides.get(ModelFunction.EVALUATOR_ARBITER))
              .isEqualTo(new GatewayBudget.Limit(1500, new BigDecimal("5")));
        });
  }

  @EnableConfigurationProperties(GatewayBudgetProperties.class)
  static class Config { }
}
