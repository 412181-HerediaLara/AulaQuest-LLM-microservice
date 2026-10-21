package ar.edu.utn.frc.tup.piv.llm.domain.generator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class GeneratorValueObjectsTest {

  @Test
  void examPlanCountsEveryTypeAndLevelEvenWhenAbsent() {
    var plan = new ExamPlan(List.of(new PlanSlot(QuestionType.OPEN_ANSWER, Difficulty.HARD)));

    assertThat(plan.countByType()).hasSize(QuestionType.values().length).containsEntry(QuestionType.OPEN_ANSWER, 1);
    assertThat(plan.countByDifficulty()).hasSize(Difficulty.values().length).containsEntry(Difficulty.EASY, 0);
  }

  @Test
  void examPlanDoesNotShareItsListWithTheCaller() {
    var slots = new ArrayList<>(List.of(new PlanSlot(QuestionType.OPEN_ANSWER, Difficulty.HARD)));
    var plan = new ExamPlan(slots);

    slots.clear();

    assertThat(plan.size()).isEqualTo(1);
  }

  @Test
  void requestsAndScopesTolerateMissingCollections() {
    assertThat(new PlanRequest(1, null, null).typePercent()).isEmpty();
    assertThat(new PlanRequest(1, Map.of(QuestionType.OPEN_ANSWER, 100), null).typePercent()).hasSize(1);
    assertThat(new MaterialScope(null, null).documents()).isEmpty();
    assertThat(new DocumentCandidates(UUID.randomUUID(), List.of()).fragments()).isEmpty();
  }

  @Test
  void eachAnswerVariantReportsItsType() {
    assertThat(new QuestionAnswer.Choice(List.of("a", "b"), 0).type()).isEqualTo(QuestionType.MULTIPLE_CHOICE);
    assertThat(new QuestionAnswer.TrueFalse(true).type()).isEqualTo(QuestionType.TRUE_FALSE);
    assertThat(new QuestionAnswer.SingleWord("hash").type()).isEqualTo(QuestionType.SHORT_ANSWER);
    assertThat(new QuestionAnswer.Essay("guía").type()).isEqualTo(QuestionType.OPEN_ANSWER);
  }

  @Test
  void aGeneratedQuestionTakesItsTypeFromTheAnswer() {
    var source = GeneratorFixtures.fragment(UUID.randomUUID(), "a.pdf", 1, 0);
    var question = new GeneratedQuestion("¿Enunciado?", new QuestionAnswer.TrueFalse(false), Difficulty.EASY, source);

    assertThat(question.type()).isEqualTo(QuestionType.TRUE_FALSE);
  }

  @Test
  void exceptionsExposeTheirDetails() {
    var invalid = new InvalidGenerationRequestException(List.of("uno", "dos"));
    var insufficient = new InsufficientMaterialException(5, 2);
    var cause = new IllegalStateException("causa");
    var schema = new InvalidQuestionException(List.of("falta type"), cause);

    assertThat(invalid.violations()).containsExactly("uno", "dos");
    assertThat(invalid).hasMessage("uno; dos");
    assertThat(insufficient.required()).isEqualTo(5);
    assertThat(insufficient.available()).isEqualTo(2);
    assertThat(insufficient).hasMessageContaining("5").hasMessageContaining("2");
    assertThat(schema.errors()).containsExactly("falta type");
    assertThat(schema).hasCause(cause);
  }

  @Test
  void limitsAreValidatedWhenBuilt() {
    var request = GeneratorLimits.defaults().request();
    var question = GeneratorLimits.defaults().question();

    assertThatThrownBy(() -> new GeneratorLimits(null, question)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new GeneratorLimits(request, null)).isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new GeneratorLimits.RequestLimits(0, 1, 1, 1)).hasMessageContaining("maxQuestions");
    assertThatThrownBy(() -> new GeneratorLimits.RequestLimits(1, 0, 1, 1)).hasMessageContaining("maxDocuments");
    assertThatThrownBy(() -> new GeneratorLimits.RequestLimits(1, 1, 0, 1)).hasMessageContaining("maxFocusTopicChars");
    assertThatThrownBy(() -> new GeneratorLimits.RequestLimits(1, 1, 1, 0)).hasMessageContaining("maxInstructionsChars");
    assertThatThrownBy(() -> new GeneratorLimits.LengthRange(0, 5)).hasMessageContaining("min");
    assertThatThrownBy(() -> new GeneratorLimits.LengthRange(6, 5)).hasMessageContaining("supera");
    var range = new GeneratorLimits.LengthRange(1, 5);
    assertThatThrownBy(() -> new GeneratorLimits.QuestionLimits(range, range, 1, 5, 5)).hasMessageContaining("al menos 2");
    assertThatThrownBy(() -> new GeneratorLimits.QuestionLimits(range, range, 4, 0, 5)).hasMessageContaining("optionMaxChars");
    assertThatThrownBy(() -> new GeneratorLimits.QuestionLimits(range, range, 4, 5, 0)).hasMessageContaining("singleWordMaxChars");
  }

  @Test
  void theDefaultsMatchTheDocumentedValues() {
    var limits = GeneratorLimits.defaults();

    assertThat(limits.request()).isEqualTo(new GeneratorLimits.RequestLimits(30, 5, 200, 1000));
    assertThat(limits.question().choiceOptions()).isEqualTo(4);
    assertThat(limits.question().statement()).isEqualTo(new GeneratorLimits.LengthRange(10, 500));
    assertThat(limits.question().essayAnswer()).isEqualTo(new GeneratorLimits.LengthRange(20, 1000));
  }
}
