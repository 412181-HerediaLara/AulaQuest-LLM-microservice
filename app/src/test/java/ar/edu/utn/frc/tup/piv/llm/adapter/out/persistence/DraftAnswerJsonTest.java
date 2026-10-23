package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.generator.QuestionAnswer;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.QuestionType;
import com.fasterxml.jackson.databind.ObjectMapper;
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
