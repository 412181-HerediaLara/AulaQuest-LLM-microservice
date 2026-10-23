package ar.edu.utn.frc.tup.piv.llm.domain.generator;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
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

  private static QuestionAnswer.Numeric numeric(String value) {
    return new QuestionAnswer.Numeric(new BigDecimal(value), BigDecimal.ZERO);
  }

  @Test
  void aNumberPresentInTheFragmentIsGroundedWithCommaOrPoint() {
    assertThat(AnswerGrounding.errorsOf(question(numeric("443"), "HTTPS usa el puerto 443."))).isEmpty();
    assertThat(AnswerGrounding.errorsOf(question(numeric("0.75"), "la carga supera 0,75 y crece"))).isEmpty();
    assertThat(AnswerGrounding.errorsOf(question(numeric("2.5"), "tarda 2.50 segundos"))).isEmpty();
    assertThat(AnswerGrounding.errorsOf(question(numeric("8"), "ocupa 8,0 bytes"))).isEmpty();
    assertThat(AnswerGrounding.errorsOf(question(numeric("-5"), "baja a -5 grados"))).isEmpty();
    assertThat(AnswerGrounding.errorsOf(question(numeric("8.0"), "ocupa 8 bytes"))).isEmpty();
  }

  @Test
  void aNumberMissingOrOnlyInsideAnotherNumberIsRejected() {
    String error = "expectedValue debe aparecer en el fragmento fuente";
    assertThat(AnswerGrounding.errorsOf(question(numeric("4"), "HTTPS usa el puerto 443."))).containsExactly(error);
    assertThat(AnswerGrounding.errorsOf(question(numeric("43"), "HTTPS usa el puerto 443."))).containsExactly(error);
    assertThat(AnswerGrounding.errorsOf(question(numeric("2.5"), "tarda 2.55 segundos"))).containsExactly(error);
    assertThat(AnswerGrounding.errorsOf(question(numeric("8"), "ocupa 8.5 bytes"))).containsExactly(error);
    assertThat(AnswerGrounding.errorsOf(question(numeric("5"), "baja a -5 grados"))).containsExactly(error);
    assertThat(AnswerGrounding.errorsOf(question(numeric("4"), "usa IPv4"))).containsExactly(error);
    assertThat(AnswerGrounding.errorsOf(question(numeric("3"), "sin números"))).containsExactly(error);
  }

  @Test
  void eachWordAndNumericBlankOfAClozeIsChecked() {
    var cloze =
        new QuestionAnswer.Cloze(
            "Se ___ al superar ___; usa ___.",
            List.of(
                new QuestionAnswer.Blank(BigDecimal.ONE, new QuestionAnswer.SingleWord("árbol")),
                new QuestionAnswer.Blank(BigDecimal.ONE, numeric("0.75")),
                new QuestionAnswer.Blank(BigDecimal.ONE, new QuestionAnswer.Choice(List.of("a", "b"), 0)),
                new QuestionAnswer.Blank(BigDecimal.ONE, numeric("9"))));

    assertThat(AnswerGrounding.errorsOf(question(cloze, "La tabla se redimensiona al superar 0,75.")))
        .containsExactly(
            "hueco 1: correctAnswer debe aparecer en el fragmento fuente",
            "hueco 4: expectedValue debe aparecer en el fragmento fuente");
    assertThat(AnswerGrounding.errorsOf(question(cloze, "Un árbol supera 0,75 o 9 niveles."))).isEmpty();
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
