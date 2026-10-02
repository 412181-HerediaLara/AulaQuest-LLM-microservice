package ar.edu.utn.frc.tup.piv.llm.domain.generator;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AnswerGroundingTest {

  private static GeneratedQuestion question(QuestionAnswer answer, String fragmentText) {
    var fragment = new SourceFragment(UUID.randomUUID(), UUID.randomUUID(), "a.pdf", 1, 0, fragmentText);
    return new GeneratedQuestion("¿Cómo se llama el proceso?", answer, Difficulty.EASY, fragment);
  }

  @Test
  void aSingleWordPresentInTheFragmentIsGrounded() {
    var question =
        question(new QuestionAnswer.SingleWord("hash"), "Una función de Hash mapea claves.");

    assertThat(AnswerGrounding.errorsOf(question)).isEmpty();
  }

  @Test
  void accentsAndCaseDoNotMatter() {
    var question =
        question(new QuestionAnswer.SingleWord("Normalización"), "la normalizacion evita redundancia");

    assertThat(AnswerGrounding.errorsOf(question)).isEmpty();
  }

  @Test
  void aSingleWordMissingFromTheFragmentIsRejected() {
    var question = question(new QuestionAnswer.SingleWord("árbol"), "Una función mapea claves.");

    assertThat(AnswerGrounding.errorsOf(question))
        .containsExactly("correctAnswer debe aparecer en el fragmento fuente");
  }

  @Test
  void aWordInsideALongerWordIsNotGrounded() {
    var question =
        question(new QuestionAnswer.SingleWord("var"), "Una variable guarda un valor.");

    assertThat(AnswerGrounding.errorsOf(question))
        .containsExactly("correctAnswer debe aparecer en el fragmento fuente");
  }

  @Test
  void aWordNextToPunctuationIsGrounded() {
    var question =
        question(new QuestionAnswer.SingleWord("hash"), "La estructura (hash), o \"hash\".");

    assertThat(AnswerGrounding.errorsOf(question)).isEmpty();
  }

  @Test
  void theAnswerIsMatchedLiterallyAndNotAsARegex() {
    var question = question(new QuestionAnswer.SingleWord("a.b"), "el valor axb no coincide");

    assertThat(AnswerGrounding.errorsOf(question))
        .containsExactly("correctAnswer debe aparecer en el fragmento fuente");
  }

  @Test
  void otherTypesAreLeftToTheTeacherReview() {
    assertThat(AnswerGrounding.errorsOf(question(new QuestionAnswer.TrueFalse(true), "x"))).isEmpty();
    assertThat(AnswerGrounding.errorsOf(question(new QuestionAnswer.Essay("guía"), "x"))).isEmpty();
    assertThat(
            AnswerGrounding.errorsOf(
                question(new QuestionAnswer.Choice(List.of("a", "b"), 0), "x")))
        .isEmpty();
  }
}
