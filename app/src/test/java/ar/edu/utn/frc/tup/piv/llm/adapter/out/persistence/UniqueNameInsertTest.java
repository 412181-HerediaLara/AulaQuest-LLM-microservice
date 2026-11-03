package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import java.sql.SQLException;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;

/** Solo el índice del nombre se traduce a "nombre tomado". */
class UniqueNameInsertTest {
  private static final String INDEX = "rubric_families_course_name_active_unique";

  private static Runnable failing(String message) {
    return () -> {
      throw new DuplicateKeyException("dup", new SQLException(message));
    };
  }

  @Test
  void theNameIndexBecomesTheCatalogCode() {
    assertThatThrownBy(() -> UniqueNameInsert.run(failing("violates unique constraint \"" + INDEX + "\""), INDEX,
        "LLM_RUBRIC_NAME_TAKEN", "R"))
        .isInstanceOfSatisfying(CodedException.class, e -> {
          assertThat(e.code()).isEqualTo("LLM_RUBRIC_NAME_TAKEN");
          assertThat(e.params()).containsEntry("name", "R");
          assertThat(e.getCause()).isInstanceOf(DuplicateKeyException.class);
        });
  }

  @Test
  void anotherDuplicateOrNoneIsLeftAlone() {
    assertThatThrownBy(() -> UniqueNameInsert.run(failing("other_unique"), INDEX, "X", "R"))
        .isInstanceOf(DuplicateKeyException.class);
    assertThatThrownBy(() -> UniqueNameInsert.run(failing(null), INDEX, "X", "R"))
        .isInstanceOf(DuplicateKeyException.class);
    assertThatCode(() -> UniqueNameInsert.run(() -> { }, INDEX, "X", "R")).doesNotThrowAnyException();
  }
}
