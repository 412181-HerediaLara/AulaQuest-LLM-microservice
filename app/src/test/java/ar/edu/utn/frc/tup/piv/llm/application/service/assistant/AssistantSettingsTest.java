package ar.edu.utn.frc.tup.piv.llm.application.service.assistant;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.service.assistant.AssistantSettings.StepCaps;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.Assistance;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.io.ClassPathResource;

/** ASSISTED and AGENT read their own per-step caps; an unset level value falls
 * back to the shared one; the socratic level keeps the shared caps. */
class AssistantSettingsTest {
  private static final StepCaps SOCRATIC_DEFAULTS =
      new StepCaps(4096, Duration.ofMillis(60_000), 40_000, 200_000, 200, 8);

  private final ApplicationContextRunner bare = new ApplicationContextRunner()
      .withUserConfiguration(AssistantSettings.class);

  private final ApplicationContextRunner withYaml = bare.withInitializer(context -> {
    try {
      new YamlPropertySourceLoader().load("application.yml", new ClassPathResource("application.yml"))
          .forEach(source -> context.getEnvironment().getPropertySources().addLast(source));
    } catch (IOException failure) {
      throw new UncheckedIOException(failure);
    }
  });

  @Test
  void eachLevelGetsItsOwnDefaultCapsAndSocraticKeepsTheSharedOnes() {
    bare.run(context -> {
      var settings = context.getBean(AssistantSettings.class);
      assertThat(settings.caps(Assistance.ASSISTED))
          .isEqualTo(new StepCaps(4096, Duration.ofMillis(60_000), 60_000, 300_000, 200, 8));
      assertThat(settings.caps(Assistance.AGENT))
          .isEqualTo(new StepCaps(4096, Duration.ofMillis(90_000), 120_000, 600_000, 200, 12));
      assertThat(settings.caps(Assistance.SOCRATIC_TUTOR)).isEqualTo(SOCRATIC_DEFAULTS);
    });
  }

  @Test
  void theApplicationYamlHoldsTheSameDefaults() {
    withYaml.run(context -> {
      var settings = context.getBean(AssistantSettings.class);
      assertThat(settings.caps(Assistance.ASSISTED).maxOutputTokens()).isEqualTo(4096);
      assertThat(settings.caps(Assistance.AGENT).maxOutputTokens()).isEqualTo(4096);
      assertThat(settings.caps(Assistance.ASSISTED).maxMessages()).isEqualTo(200);
      assertThat(settings.caps(Assistance.AGENT).maxMessages()).isEqualTo(200);
      assertThat(settings.caps(Assistance.AGENT).stepTimeout()).isEqualTo(Duration.ofSeconds(90));
      assertThat(settings.caps(Assistance.AGENT).maxRequestChars()).isEqualTo(600_000);
      assertThat(settings.caps(Assistance.SOCRATIC_TUTOR)).isEqualTo(SOCRATIC_DEFAULTS);
    });
  }

  @Test
  void anExplicitSharedVariableWinsOverTheLevelDefaultInBothLevels() {
    withYaml.withPropertyValues("LLM_ASSISTANT_MAX_OUTPUT_TOKENS=1500", "LLM_ASSISTANT_MAX_TOOL_CALLS=3")
        .run(context -> {
          var settings = context.getBean(AssistantSettings.class);
          assertThat(settings.caps(Assistance.ASSISTED).maxOutputTokens()).isEqualTo(1500);
          assertThat(settings.caps(Assistance.AGENT).maxOutputTokens()).isEqualTo(1500);
          assertThat(settings.caps(Assistance.AGENT).maxToolCalls()).isEqualTo(3);
          assertThat(settings.caps(Assistance.SOCRATIC_TUTOR).maxOutputTokens()).isEqualTo(1500);
          assertThat(settings.caps(Assistance.AGENT).maxContextChars()).isEqualTo(120_000);
        });
    bare.withPropertyValues("LLM_ASSISTANT_MAX_OUTPUT_TOKENS=1500")
        .run(context -> assertThat(context.getBean(AssistantSettings.class).caps(Assistance.AGENT)
            .maxOutputTokens()).isEqualTo(1500));
  }

  @Test
  void aLevelVariableWinsOverTheSharedOneAndTouchesOnlyItsLevel() {
    withYaml.withPropertyValues("LLM_ASSISTANT_MAX_OUTPUT_TOKENS=1500",
        "LLM_ASSISTANT_AGENT_MAX_OUTPUT_TOKENS=8000", "LLM_ASSISTANT_ASSISTED_STEP_TIMEOUT_MS=45000")
        .run(context -> {
          var settings = context.getBean(AssistantSettings.class);
          assertThat(settings.caps(Assistance.AGENT).maxOutputTokens()).isEqualTo(8000);
          assertThat(settings.caps(Assistance.ASSISTED).maxOutputTokens()).isEqualTo(1500);
          assertThat(settings.caps(Assistance.ASSISTED).stepTimeout()).isEqualTo(Duration.ofSeconds(45));
          assertThat(settings.caps(Assistance.AGENT).stepTimeout()).isEqualTo(Duration.ofSeconds(90));
        });
  }

  @Test
  void levelValuesNeverSetFallBackToTheSharedValues() {
    var settings = new AssistantSettings();
    settings.setMaxOutputTokens(700);
    settings.setStepTimeoutMs(20_000);
    settings.setMaxContextChars(900);
    settings.setMaxRequestChars(9000);
    settings.setMaxMessages(9);
    settings.setMaxToolCalls(1);
    var shared = new StepCaps(700, Duration.ofSeconds(20), 900, 9000, 9, 1);

    assertThat(settings.caps(Assistance.ASSISTED)).isEqualTo(shared);
    assertThat(settings.caps(Assistance.AGENT)).isEqualTo(shared);

    settings.setAgentMaxOutputTokens(5000);
    settings.setAgentStepTimeoutMs(70_000);
    settings.setAgentMaxContextChars(5001);
    settings.setAgentMaxRequestChars(5002);
    settings.setAgentMaxMessages(50);
    settings.setAgentMaxToolCalls(5);
    settings.setAssistedMaxOutputTokens(3000);
    settings.setAssistedStepTimeoutMs(30_000);
    settings.setAssistedMaxContextChars(3001);
    settings.setAssistedMaxRequestChars(3002);
    settings.setAssistedMaxMessages(30);
    settings.setAssistedMaxToolCalls(3);

    assertThat(settings.caps(Assistance.AGENT))
        .isEqualTo(new StepCaps(5000, Duration.ofSeconds(70), 5001, 5002, 50, 5));
    assertThat(settings.caps(Assistance.ASSISTED))
        .isEqualTo(new StepCaps(3000, Duration.ofSeconds(30), 3001, 3002, 30, 3));
    assertThat(settings.caps(Assistance.SOCRATIC_TUTOR)).isEqualTo(shared);
  }
}
