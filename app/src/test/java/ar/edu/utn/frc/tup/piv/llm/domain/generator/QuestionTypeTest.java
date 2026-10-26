package ar.edu.utn.frc.tup.piv.llm.domain.generator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class QuestionTypeTest {

  @Test
  @DisplayName("fromStored lee los nombres del banco y los anteriores al renombre")
  void readsTheCurrentAndTheLegacyNames() {
    assertThat(QuestionType.fromStored("SHORT_ANSWER")).isEqualTo(QuestionType.SHORT_ANSWER);
    assertThat(QuestionType.fromStored("SINGLE_WORD")).isEqualTo(QuestionType.SHORT_ANSWER);
    assertThat(QuestionType.fromStored("OPEN_ANSWER")).isEqualTo(QuestionType.OPEN_ANSWER);
    assertThat(QuestionType.fromStored("ESSAY")).isEqualTo(QuestionType.OPEN_ANSWER);
  }

  @Test
  @DisplayName("legacyName es el nombre anterior y los demás tipos no cambian")
  void legacyNameIsTheNameBeforeTheRenaming() {
    assertThat(QuestionType.SHORT_ANSWER.legacyName()).isEqualTo("SINGLE_WORD");
    assertThat(QuestionType.OPEN_ANSWER.legacyName()).isEqualTo("ESSAY");
    assertThat(QuestionType.MULTIPLE_CHOICE.legacyName()).isEqualTo("MULTIPLE_CHOICE");
    assertThat(QuestionType.TRUE_FALSE.legacyName()).isEqualTo("TRUE_FALSE");
  }

  @Test
  @DisplayName("fromStored rechaza un nombre que no es de ningún tipo")
  void rejectsAnUnknownName() {
    assertThatThrownBy(() -> QuestionType.fromStored("CALCULATED"))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
