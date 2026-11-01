package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.generator.QuestionAnswer;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.QuestionType;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Serialización y lectura de las respuestas guardadas en la columna answer. */
class DraftAnswerJsonTest {

  private final DraftAnswerJson answers = new DraftAnswerJson(new ObjectMapper());

  @Test
  void writesAndReadsTheOriginalTypes() {
    assertRoundTrip(QuestionType.MULTIPLE_CHOICE, new QuestionAnswer.Choice(List.of("a", "b"), 1));
    assertRoundTrip(QuestionType.TRUE_FALSE, new QuestionAnswer.TrueFalse(true));
    assertRoundTrip(QuestionType.SHORT_ANSWER, new QuestionAnswer.SingleWord("pila"));
    assertRoundTrip(QuestionType.OPEN_ANSWER, new QuestionAnswer.Essay("Una respuesta guía"));
  }

  @Test
  void writesAndReadsTheStructuredTypes() {
    assertRoundTrip(
        QuestionType.MATCHING,
        new QuestionAnswer.Matching(
            List.of(new QuestionAnswer.Pair("Pila", "LIFO"), new QuestionAnswer.Pair("Cola", "FIFO"))));
    assertRoundTrip(QuestionType.ORDERING, new QuestionAnswer.Ordering(List.of("a", "b", "c")));
    assertRoundTrip(
        QuestionType.MISSING_WORD,
        new QuestionAnswer.MissingWord(
            "Una pila apila y ___ elementos.",
            List.of(new QuestionAnswer.Gap(List.of("desapila", "encola"), 0))));
  }

  private static final QuestionAnswer.Cloze CLOZE =
      new QuestionAnswer.Cloze(
          "Se ___ al superar ___; usa ___.",
          List.of(
              new QuestionAnswer.Blank(BigDecimal.ONE, new QuestionAnswer.SingleWord("redimensiona")),
              new QuestionAnswer.Blank(
                  new BigDecimal("2.5"), new QuestionAnswer.Numeric(new BigDecimal("0.75"), BigDecimal.ZERO)),
              new QuestionAnswer.Blank(
                  BigDecimal.ONE, new QuestionAnswer.Choice(List.of("a", "b", "c", "d"), 2))));

  @Test
  void writesAndReadsSeveralCorrectOptions() {
    assertRoundTrip(
        QuestionType.MULTIPLE_CHOICE,
        new QuestionAnswer.Choice(List.of("a", "b", "c", "d", "e"), List.of(0, 3)));
  }

  @Test
  void aSingleCorrectOptionKeepsTheStoredFormatOfAlways() throws Exception {
    String stored = new DraftAnswerJson(new com.fasterxml.jackson.databind.ObjectMapper())
        .write(new QuestionAnswer.Choice(List.of("a", "b"), 1));

    org.assertj.core.api.Assertions.assertThat(stored)
        .contains("\"correct_option_index\":1")
        .doesNotContain("correct_option_indexes");
  }

  @Test
  void writesAndReadsNumericAndCloze() {
    assertRoundTrip(
        QuestionType.NUMERIC, new QuestionAnswer.Numeric(new BigDecimal("3.5"), new BigDecimal("0.1")));
    assertRoundTrip(QuestionType.CLOZE, CLOZE);
  }

  @Test
  void writesNumericAndClozeInSnakeCase() throws Exception {
    var mapper = new ObjectMapper();
    var numeric =
        mapper.readTree(answers.write(new QuestionAnswer.Numeric(new BigDecimal("3.5"), BigDecimal.ZERO)));
    var cloze = mapper.readTree(answers.write(CLOZE));

    assertThat(numeric.path("expected_value").asDouble()).isEqualTo(3.5);
    assertThat(numeric.path("tolerance").asInt()).isZero();
    assertThat(cloze.path("text").asText()).isEqualTo("Se ___ al superar ___; usa ___.");
    assertThat(cloze.path("blanks").get(0).path("type").asText()).isEqualTo("SHORT_ANSWER");
    assertThat(cloze.path("blanks").get(0).path("correct_answer").asText()).isEqualTo("redimensiona");
    assertThat(cloze.path("blanks").get(1).path("points").asDouble()).isEqualTo(2.5);
    assertThat(cloze.path("blanks").get(1).path("expected_value").asDouble()).isEqualTo(0.75);
    assertThat(cloze.path("blanks").get(2).path("correct_option_index").asInt()).isEqualTo(2);
  }

  @Test
  void aBlankOfAnotherTypeCannotBeWritten() {
    var cloze =
        new QuestionAnswer.Cloze(
            "Un ___ y otro ___.",
            List.of(
                new QuestionAnswer.Blank(BigDecimal.ONE, new QuestionAnswer.TrueFalse(true)),
                new QuestionAnswer.Blank(BigDecimal.ONE, new QuestionAnswer.SingleWord("x"))));

    assertThatThrownBy(() -> answers.write(cloze))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("Hueco desconocido: TRUE_FALSE");
  }

  @Test
  void aNumericOrClozeAnswerWithoutItsFieldsFails() {
    assertThatThrownBy(() -> answers.read(QuestionType.NUMERIC, "{\"tolerance\":0}"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("número expected_value");
    assertThatThrownBy(() -> answers.read(QuestionType.NUMERIC, "{\"expected_value\":1,\"tolerance\":\"0\"}"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("número tolerance");
    assertThatThrownBy(() -> answers.read(QuestionType.CLOZE, "{\"text\":\"x\"}"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("lista blanks");
    assertThatThrownBy(() -> answers.read(QuestionType.CLOZE, "{\"blanks\":[]}"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("texto text");
    assertThatThrownBy(
            () -> answers.read(QuestionType.CLOZE, "{\"text\":\"x\",\"blanks\":[{\"type\":\"TRUE_FALSE\"}]}"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("hueco de tipo inválido");
    assertThatThrownBy(
            () ->
                answers.read(
                    QuestionType.CLOZE,
                    "{\"text\":\"x\",\"blanks\":[{\"type\":\"SHORT_ANSWER\",\"correct_answer\":\"a\"}]}"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("número points");
    assertThatThrownBy(
            () ->
                answers.read(
                    QuestionType.CLOZE,
                    "{\"text\":\"x\",\"blanks\":[{\"type\":\"MULTIPLE_CHOICE\",\"points\":1,\"options\":[\"a\"]}]}"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("número correct_option_index");
  }

  @Test
  void readsTheLegacyFormsOfTheOriginalTypes() {
    assertThat(
            answers.read(
                QuestionType.MULTIPLE_CHOICE, "{\"options\":[\"a\",\"b\"],\"correctIndex\":1}"))
        .isEqualTo(new QuestionAnswer.Choice(List.of("a", "b"), 1));
    assertThat(answers.read(QuestionType.MULTIPLE_CHOICE, "{\"correctIndex\":2}"))
        .isEqualTo(new QuestionAnswer.Choice(List.of(), 2));
    assertThat(answers.read(QuestionType.TRUE_FALSE, "{\"correct\":true}"))
        .isEqualTo(new QuestionAnswer.TrueFalse(true));
    assertThat(answers.read(QuestionType.SHORT_ANSWER, "{\"key\":\"pila\"}"))
        .isEqualTo(new QuestionAnswer.SingleWord("pila"));
    assertThat(answers.read(QuestionType.OPEN_ANSWER, "{\"expectedAnswer\":\"guía\"}"))
        .isEqualTo(new QuestionAnswer.Essay("guía"));
  }

  @Test
  void readsAnAbsentAnswerAsNull() {
    assertThat(answers.read(QuestionType.MATCHING, null)).isNull();
    assertThat(answers.read(QuestionType.MATCHING, "  ")).isNull();
    assertThat(answers.write(null)).isNull();
  }

  @Test
  void aStructuredAnswerWithoutItsFieldsFails() {
    assertThatThrownBy(() -> answers.read(QuestionType.MATCHING, "{}"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("lista pairs");
    assertThatThrownBy(
            () -> answers.read(QuestionType.MATCHING, "{\"pairs\":[{\"right\":\"1\"}]}"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("texto left");
    assertThatThrownBy(() -> answers.read(QuestionType.ORDERING, "{}"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("lista ordered_items");
    assertThatThrownBy(() -> answers.read(QuestionType.ORDERING, "{\"ordered_items\":[\"a\",1]}"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("elemento no textual");
    assertThatThrownBy(() -> answers.read(QuestionType.MISSING_WORD, "{\"gaps\":[]}"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("texto text");
    assertThatThrownBy(
            () ->
                answers.read(
                    QuestionType.MISSING_WORD,
                    "{\"text\":\"x\",\"gaps\":[{\"options\":[\"a\",\"b\"]}]}"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("número correct_index");
  }

  @Test
  void malformedJsonFails() {
    assertThatThrownBy(() -> answers.read(QuestionType.ORDERING, "{"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("Error al leer respuesta JSON");
  }

  private void assertRoundTrip(QuestionType type, QuestionAnswer answer) {
    assertThat(answers.read(type, answers.write(answer))).isEqualTo(answer);
  }
}
