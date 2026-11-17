package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.math.BigDecimal;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** Los límites diarios de moderación social salen de la configuración y pisan los de por defecto. */
class GatewayBudgetPropertiesTest {

  private static GatewayBudgetProperties.Limit limit(int calls, String cost) {
    GatewayBudgetProperties.Limit limit = new GatewayBudgetProperties.Limit();
    limit.setMaxCalls(calls);
    limit.setMaxCostUsd(new BigDecimal(cost));
    return limit;
  }

  private static GatewayBudgetProperties properties(Map<String, GatewayBudgetProperties.Limit> limits) {
    GatewayBudgetProperties properties = new GatewayBudgetProperties();
    properties.setLimits(limits);
    return properties;
  }

  @Test
  void aDeclaredLimitReplacesTheDefaultAndTheRestKeepTheirs() {
    GatewayBudget budget = new GatewayBudget(properties(Map.of("social-moderation", limit(7, "3"))),
        new ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext());

    assertThat(budget.snapshot(ModelFunction.SOCIAL_MODERATION).limit())
        .isEqualTo(new GatewayBudget.Limit(7, new BigDecimal("3")));
    assertThat(budget.snapshot(ModelFunction.TUTOR).limit())
        .isEqualTo(new GatewayBudget().snapshot(ModelFunction.TUTOR).limit());
  }

  @Test
  void functionNamesAcceptHyphensUnderscoresAndAnyCase() {
    Map<ModelFunction, GatewayBudget.Limit> overrides = properties(Map.of(
        "SOCIAL_MODERATION_QUEUE", limit(1, "1"), "social-moderation-batch", limit(2, "2"))).overrides();

    assertThat(overrides).containsOnlyKeys(
        ModelFunction.SOCIAL_MODERATION_QUEUE, ModelFunction.SOCIAL_MODERATION_BATCH);
  }

  @Test
  void aNullMapMeansNoOverrides() {
    GatewayBudgetProperties properties = new GatewayBudgetProperties();
    properties.setLimits(null);

    assertThat(properties.overrides()).isEmpty();
    assertThat(properties.getLimits()).isEmpty();
  }

  @Test
  void anUnknownFunctionOrANonPositiveLimitStopsStartup() {
    assertThatThrownBy(() -> properties(Map.of("not-a-function", limit(1, "1"))).overrides())
        .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("not-a-function");
    assertThatThrownBy(() -> properties(Map.of("social-moderation", limit(0, "1"))).overrides())
        .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("positivos");
    assertThatThrownBy(() -> properties(Map.of("social-moderation", limit(1, "0"))).overrides())
        .isInstanceOf(IllegalArgumentException.class);
    GatewayBudgetProperties.Limit noCost = new GatewayBudgetProperties.Limit();
    noCost.setMaxCalls(1);
    noCost.setMaxCostUsd(null);
    assertThatThrownBy(() -> properties(Map.of("social-moderation", noCost)).overrides())
        .isInstanceOf(IllegalArgumentException.class);
  }

  @EnableConfigurationProperties(GatewayBudgetProperties.class)
  static class Props { }

  @Test
  void theApplicationYmlDeclaresTheThreeSocialModerationBudgets() {
    new ApplicationContextRunner()
        .withInitializer(new ConfigDataApplicationContextInitializer())
        .withUserConfiguration(Props.class)
        .run(context -> {
          GatewayBudget budget = new GatewayBudget(context.getBean(GatewayBudgetProperties.class),
        new ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext());

          assertThat(budget.snapshot(ModelFunction.SOCIAL_MODERATION).limit().maxCalls()).isEqualTo(100_000);
          assertThat(budget.snapshot(ModelFunction.SOCIAL_MODERATION_QUEUE).limit().maxCalls()).isEqualTo(100_000);
          assertThat(budget.snapshot(ModelFunction.SOCIAL_MODERATION_BATCH).limit().maxCalls()).isEqualTo(5_000);
        });
  }

  // LLM-EP12-H02 · T5: el corrector declara su presupuesto con su clave propia.
  @Test
  void theApplicationYmlDeclaresTheOpenAnswerGraderBudget() {
    new ApplicationContextRunner()
        .withInitializer(new ConfigDataApplicationContextInitializer())
        .withUserConfiguration(Props.class)
        .run(context -> {
          GatewayBudget budget = new GatewayBudget(context.getBean(GatewayBudgetProperties.class),
        new ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext());

          var limit = budget.snapshot(ModelFunction.OPEN_ANSWER_GRADER).limit();
          assertThat(limit.maxCalls()).isEqualTo(6_000);
          assertThat(limit.maxCostUsd()).isEqualByComparingTo("5");
        });
  }

  @Test
  void theDefaultsReproduceTodaysBudget() {
    new ApplicationContextRunner()
        .withInitializer(new ConfigDataApplicationContextInitializer())
        .withUserConfiguration(Props.class)
        .run(context -> {
          GatewayBudget budget = new GatewayBudget(context.getBean(GatewayBudgetProperties.class),
              new ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext());

          var limit = budget.snapshot(ModelFunction.PRACTICAL_GRADER).limit();
          assertThat(limit).isEqualTo(new GatewayBudget().snapshot(ModelFunction.PRACTICAL_GRADER).limit());
          assertThat(limit.maxCalls()).isEqualTo(2_000);
          assertThat(limit.maxCostUsd()).isEqualByComparingTo("20");
        });
  }

  @Test
  void theDailyPracticalCapIsReadFromConfiguration() {
    new ApplicationContextRunner()
        .withInitializer(new ConfigDataApplicationContextInitializer())
        .withPropertyValues("LLM_GATEWAY_PRACTICAL_GRADER_MAX_CALLS=3000",
            "LLM_GATEWAY_PRACTICAL_GRADER_MAX_COST_USD=100")
        .withUserConfiguration(Props.class)
        .run(context -> {
          GatewayBudget budget = new GatewayBudget(context.getBean(GatewayBudgetProperties.class),
              new ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext());

          var limit = budget.snapshot(ModelFunction.PRACTICAL_GRADER).limit();
          assertThat(limit.maxCalls()).isEqualTo(3_000);
          assertThat(limit.maxCostUsd()).isEqualByComparingTo("100");
        });
  }
}
