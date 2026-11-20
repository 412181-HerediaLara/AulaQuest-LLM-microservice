package ar.edu.utn.frc.tup.piv.llm.configuration;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.OutputTokenCaps;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.PracticalGraderSampling;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

/** A deploy with no new environment variable keeps today's behavior: the practical grader defaults are
 * the ones the service had before them. */
class PracticalGraderDefaultsTest {

  private ApplicationContextRunner runner() {
    return new ApplicationContextRunner()
        .withInitializer(new ConfigDataApplicationContextInitializer())
        .withUserConfiguration(OutputTokenCapsConfiguration.class, PracticalGraderSamplingConfiguration.class);
  }

  @Test
  void withoutThePracticalCapItKeepsTheEvaluationCap() {
    runner().run(context -> {
      var caps = context.getBean(OutputTokenCaps.class);

      assertThat(caps.practical()).isEqualTo(caps.evaluator()).isEqualTo(8192);
    });
    runner().withPropertyValues("llm.evaluation.max-output-tokens=4096").run(context ->
        assertThat(context.getBean(OutputTokenCaps.class).practical()).isEqualTo(4096));
  }

  @Test
  void anExplicitPracticalCapWinsOverTheEvaluationCap() {
    runner().withPropertyValues("LLM_INFERENCE_PRACTICAL_MAX_OUTPUT_TOKENS=16384").run(context -> {
      var caps = context.getBean(OutputTokenCaps.class);

      assertThat(caps.practical()).isEqualTo(16_384);
      assertThat(caps.evaluator()).isEqualTo(8192);
    });
  }

  @Test
  void blankSamplingKeepsTheProviderDefaults() {
    runner().run(context ->
        assertThat(context.getBean(PracticalGraderSampling.class)).isEqualTo(PracticalGraderSampling.NONE));
  }

  @Test
  void theSamplingComesFromTheEnvironmentWhenItIsSet() {
    runner().withPropertyValues("LLM_INFERENCE_PRACTICAL_TEMPERATURE=0.1", "LLM_INFERENCE_PRACTICAL_SEED=7",
        "LLM_INFERENCE_PRACTICAL_REASONING_EFFORT=low").run(context ->
        assertThat(context.getBean(PracticalGraderSampling.class))
            .isEqualTo(new PracticalGraderSampling(0.1, 7L, "low")));
  }

  @Test
  void theDefaultsReproduceTodaysBudget() {
    runner().run(context ->
        assertThat(context.getEnvironment().getProperty("llm.inference.practical.budget.course-cap-usd"))
            .isEqualTo("5"));
  }
}
