package ar.edu.utn.frc.tup.piv.llm.application.service.generator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.generator.GeneratorLimits;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

class GeneratorPropertiesTest {

  @Test
  void withoutConfigurationTheDefaultsApply() {
    assertThat(new GeneratorProperties().limits()).isEqualTo(GeneratorLimits.defaults());
  }

  @Test
  void everyLimitCanBeConfigured() {
    var properties = new GeneratorProperties();
    properties.setMaxQuestions(12);
    properties.setMaxDocuments(2);
    properties.setMaxFocusTopicChars(50);
    properties.setMaxInstructionsChars(300);
    properties.setStatementMinChars(5);
    properties.setStatementMaxChars(100);
    properties.setChoiceOptions(3);
    properties.setOptionMaxChars(60);
    properties.setSingleWordMaxChars(20);
    properties.setEssayAnswerMinChars(8);
    properties.setEssayAnswerMaxChars(400);

    var limits = properties.limits();

    assertThat(limits.request()).isEqualTo(new GeneratorLimits.RequestLimits(12, 2, 50, 300));
    assertThat(limits.question())
        .isEqualTo(
            new GeneratorLimits.QuestionLimits(
                new GeneratorLimits.LengthRange(5, 100),
                new GeneratorLimits.LengthRange(8, 400),
                3,
                60,
                20));
  }

  @Test
  void bindsFromTheLlmGeneratorPrefixWithKebabCaseKeys() {
    var source =
        new MapConfigurationPropertySource(
            Map.of(
                "llm.generator.max-questions", "12",
                "llm.generator.choice-options", "5",
                "llm.generator.essay-answer-max-chars", "300"));

    var properties =
        new Binder(source).bind("llm.generator", Bindable.of(GeneratorProperties.class)).get();

    var limits = properties.limits();
    assertThat(limits.request().maxQuestions()).isEqualTo(12);
    assertThat(limits.question().choiceOptions()).isEqualTo(5);
    assertThat(limits.question().essayAnswer().max()).isEqualTo(300);
    assertThat(limits.request().maxDocuments()).isEqualTo(GeneratorLimits.DEFAULT_MAX_DOCUMENTS);
  }

  @Test
  void anIncoherentConfigurationIsRejectedWhenBuildingTheLimits() {
    var properties = new GeneratorProperties();
    properties.setStatementMinChars(600);

    assertThatThrownBy(properties::limits).isInstanceOf(IllegalArgumentException.class);
  }
}
