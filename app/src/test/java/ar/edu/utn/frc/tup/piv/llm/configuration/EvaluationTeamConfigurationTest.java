package ar.edu.utn.frc.tup.piv.llm.configuration;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.EvaluationTeamSettings;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayBudgetProperties;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** Los defaults del stack para el equipo de evaluación salen de application.yml, no del código. */
class EvaluationTeamConfigurationTest {
  private final ApplicationContextRunner runner = new ApplicationContextRunner()
      .withInitializer(new ConfigDataApplicationContextInitializer())
      .withUserConfiguration(ProviderRuntimeConfiguration.class, BudgetConfig.class);

  @Test
  void theShippedConfigurationDefaultsToLunaWithMediumReasoningAndTheQwenArbiter() {
    runner.run(context -> {
      var settings = context.getBean(EvaluationTeamSettings.class);
      assertThat(settings.evaluatorBModelId()).isEqualTo("gpt-6-luna");
      assertThat(settings.evaluatorBReasoningEffort()).isEqualTo("medium");
      assertThat(settings.evaluatorBMaxOutputTokens()).isEqualTo(8192);
      assertThat(settings.arbiterModelId()).isEqualTo("qwen3.8-flash");
      assertThat(settings.arbiterReasoningEffort()).isEqualTo("none");
      assertThat(settings.arbiterMaxOutputTokens()).isEqualTo(2048);
    });
  }

  @Test
  void everythingCanBeOverriddenFromTheEnvironmentAndBlankModelIdsMeanUnset() {
    runner.withPropertyValues(
            "llm.evaluation-team.evaluator-b.model-id=",
            "llm.evaluation-team.evaluator-b.reasoning-effort=high",
            "llm.evaluation-team.arbiter.model-id= otro-modelo ",
            "llm.evaluation-team.arbiter.max-output-tokens=900")
        .run(context -> {
          var settings = context.getBean(EvaluationTeamSettings.class);
          assertThat(settings.evaluatorBModelId()).isNull();
          assertThat(settings.evaluatorBReasoningEffort()).isEqualTo("high");
          assertThat(settings.arbiterModelId()).isEqualTo("otro-modelo");
          assertThat(settings.arbiterMaxOutputTokens()).isEqualTo(900);
        });
  }

  @Test
  void theShippedConfigurationDeclaresTheBudgetsOfBAndTheArbiterApartFromTheEvaluator() {
    runner.run(context -> {
      var overrides = context.getBean(GatewayBudgetProperties.class).overrides();
      assertThat(overrides.get(ModelFunction.EVALUATOR_B).maxCalls()).isEqualTo(3000);
      assertThat(overrides.get(ModelFunction.EVALUATOR_ARBITER).maxCalls()).isEqualTo(1500);
      assertThat(overrides.get(ModelFunction.EVALUATOR_ARBITER).maxCostUsd()).isEqualByComparingTo("5");
      // El evaluador A tiene su propio tope (es-k6): B y el árbitro no comparten el suyo.
      assertThat(overrides.get(ModelFunction.EVALUATOR).maxCalls()).isEqualTo(7500);
    });
  }

  @EnableConfigurationProperties(GatewayBudgetProperties.class)
  static class BudgetConfig { }
}
