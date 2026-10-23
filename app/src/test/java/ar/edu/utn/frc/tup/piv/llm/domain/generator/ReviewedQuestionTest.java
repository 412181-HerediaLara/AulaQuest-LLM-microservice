package ar.edu.utn.frc.tup.piv.llm.domain.generator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Pruebas unitarias de invariantes y transiciones de ReviewedQuestion.
 */
class ReviewedQuestionTest {

  private final SourceFragment source =
      GeneratorFixtures.fragment(UUID.randomUUID(), "doc.pdf", 1, 0);

  @Test
  @DisplayName("Invariantes del constructor rechazan valores inválidos")
  void constructorRejectsInvalidValues() {
    UUID id = UUID.randomUUID();
    QuestionAnswer answer = new QuestionAnswer.TrueFalse(true);

    assertThatThrownBy(
            () ->
                new ReviewedQuestion(
                    null, 1, QuestionType.TRUE_FALSE, Difficulty.EASY, "¿Ok?", answer,
                    ReviewStatus.PENDING, false, 0, List.of(), source))
        .isInstanceOf(NullPointerException.class);

    assertThatThrownBy(
            () ->
                new ReviewedQuestion(
                    id, 0, QuestionType.TRUE_FALSE, Difficulty.EASY, "¿Ok?", answer,
                    ReviewStatus.PENDING, false, 0, List.of(), source))
        .isInstanceOf(IllegalArgumentException.class);

    assertThatThrownBy(
            () ->
                new ReviewedQuestion(
                    id, 1, QuestionType.TRUE_FALSE, Difficulty.EASY, "¿Ok?", answer,
                    ReviewStatus.PENDING, false, -1, List.of(), source))
        .isInstanceOf(IllegalArgumentException.class);

    assertThatThrownBy(
            () ->
                new ReviewedQuestion(
                    id, 1, QuestionType.TRUE_FALSE, Difficulty.EASY, "¿Ok?", answer,
                    ReviewStatus.PENDING, false, 4, List.of(), source))
        .isInstanceOf(IllegalArgumentException.class);

    assertThatThrownBy(
            () ->
                new ReviewedQuestion(
                    id, 1, QuestionType.TRUE_FALSE, Difficulty.EASY, null, answer,
                    ReviewStatus.APPROVED, false, 0, List.of(), source))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @DisplayName("failed y regenerationsLeft reflejan el estado de la pregunta")
  void statusAndRegenerationsHelpers() {
    ReviewedQuestion valid = GeneratorFixtures.reviewedQuestion(1, ReviewStatus.PENDING, source);
    assertThat(valid.failed()).isFalse();
    assertThat(valid.regenerationsLeft()).isEqualTo(3);

    ReviewedQuestion failed = GeneratorFixtures.failedReviewedQuestion(1, source);
    assertThat(failed.failed()).isTrue();
  }

  @Test
  @DisplayName("withStatus actualiza el estado y rechaza aprobar una pregunta fallida")
  void withStatusValidations() {
    ReviewedQuestion valid = GeneratorFixtures.reviewedQuestion(1, ReviewStatus.PENDING, source);
    ReviewedQuestion approved = valid.withStatus(ReviewStatus.APPROVED);
    assertThat(approved.reviewStatus()).isEqualTo(ReviewStatus.APPROVED);

    ReviewedQuestion failed = GeneratorFixtures.failedReviewedQuestion(1, source);
    assertThatThrownBy(() -> failed.withStatus(ReviewStatus.APPROVED))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  @DisplayName("withEdit rechaza tipos incompatibles y actualiza la pregunta")
  void withEditValidations() {
    ReviewedQuestion valid = GeneratorFixtures.reviewedQuestion(1, ReviewStatus.PENDING, source);

    QuestionEdit incompatibleEdit =
        new QuestionEdit("Texto", new QuestionAnswer.Essay("Incompatible con MC"));
    assertThatThrownBy(() -> valid.withEdit(incompatibleEdit))
        .isInstanceOf(IllegalArgumentException.class);

    QuestionEdit validEdit =
        new QuestionEdit("Nuevo MC", new QuestionAnswer.Choice(List.of("1", "2"), 0));
    ReviewedQuestion edited = valid.withEdit(validEdit);
    assertThat(edited.statement()).isEqualTo("Nuevo MC");
    assertThat(edited.edited()).isTrue();
    assertThat(edited.reviewStatus()).isEqualTo(ReviewStatus.PENDING);
  }

  @Test
  @DisplayName("una edición necesita enunciado y respuesta")
  void anEditNeedsAStatementAndAnAnswer() {
    var answer = new QuestionAnswer.TrueFalse(true);

    assertThatThrownBy(() -> new QuestionEdit("   ", answer))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessage("El enunciado no puede estar vacío");
    assertThatThrownBy(() -> new QuestionEdit(null, answer)).isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> new QuestionEdit("Enunciado", null)).isInstanceOf(NullPointerException.class);
  }

  @Test
  @DisplayName("withFailedRegeneration actualiza motivos y regeneraciones consumidas")
  void withFailedRegenerationUpdatesReasons() {
    ReviewedQuestion valid = GeneratorFixtures.reviewedQuestion(1, ReviewStatus.PENDING, source);
    ReviewedQuestion afterFail =
        valid.withFailedRegeneration(List.of("Modelo no respondió formato JSON"), 1);

    assertThat(afterFail.regenerationsUsed()).isEqualTo(1);
    assertThat(afterFail.failureReasons()).containsExactly("Modelo no respondió formato JSON");
    assertThat(afterFail.statement()).isEqualTo(valid.statement());
  }
}
