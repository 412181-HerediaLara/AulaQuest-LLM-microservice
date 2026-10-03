package ar.edu.utn.frc.tup.piv.llm.domain.generator;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class GeneratedDraftTest {

  private static final SourceFragment FRAGMENT =
      new SourceFragment(UUID.randomUUID(), UUID.randomUUID(), "a.pdf", 1, 0, "El hash no ordena.");
  private static final QuestionAssignment ASSIGNMENT =
      new QuestionAssignment(new PlanSlot(QuestionType.TRUE_FALSE, Difficulty.EASY), FRAGMENT);
  private static final GeneratedQuestion QUESTION =
      new GeneratedQuestion(
          "El hash ordena las claves.", new QuestionAnswer.TrueFalse(false), Difficulty.EASY, FRAGMENT);

  @Test
  void aGeneratedPlaceKeepsItsQuestionAndHasNoFailureReasons() {
    var draft = QuestionDraft.generated(ASSIGNMENT, QUESTION, 2);

    assertThat(draft.failed()).isFalse();
    assertThat(draft.question()).isSameAs(QUESTION);
    assertThat(draft.failureReasons()).isEmpty();
    assertThat(draft.attempts()).isEqualTo(2);
    assertThat(draft.fragment()).isSameAs(FRAGMENT);
  }

  @Test
  void aFailedPlaceKeepsTheReasonsAndNoQuestion() {
    var draft = QuestionDraft.failed(ASSIGNMENT, List.of("mal"), 4);

    assertThat(draft.failed()).isTrue();
    assertThat(draft.question()).isNull();
    assertThat(draft.failureReasons()).containsExactly("mal");
    assertThat(draft.slot()).isEqualTo(ASSIGNMENT.slot());
  }

  @Test
  void nullReasonsBecomeEmptyAndTheListIsCopied() {
    assertThat(new QuestionDraft(ASSIGNMENT.slot(), FRAGMENT, QUESTION, null, 1).failureReasons())
        .isEmpty();
    var reasons = new ArrayList<>(List.of("a"));
    var draft = QuestionDraft.failed(ASSIGNMENT, reasons, 1);
    reasons.add("b");

    assertThat(draft.failureReasons()).containsExactly("a");
  }

  @Test
  void aDraftSeparatesGeneratedFromFailedPlaces() {
    var ok = QuestionDraft.generated(ASSIGNMENT, QUESTION, 1);
    var ko = QuestionDraft.failed(ASSIGNMENT, List.of("mal"), 4);

    var draft = new GeneratedDraft(List.of(ok, ko), ModelUsage.none("v1"));

    assertThat(draft.questions()).containsExactly(ok, ko);
    assertThat(draft.generated()).containsExactly(QUESTION);
    assertThat(draft.failed()).containsExactly(ko);
  }

  @Test
  void usageStartsEmptyAndAddsEveryCall() {
    var usage = ModelUsage.none("v1").plus("p1", "m1", 10, 5).plus("p2", "m2", null, null);

    assertThat(ModelUsage.none("v1").calls()).isZero();
    assertThat(usage.promptVersion()).isEqualTo("v1");
    assertThat(usage.provider()).isEqualTo("p2");
    assertThat(usage.model()).isEqualTo("m2");
    assertThat(usage.inputTokens()).isEqualTo(10);
    assertThat(usage.outputTokens()).isEqualTo(5);
    assertThat(usage.calls()).isEqualTo(2);
  }
}
