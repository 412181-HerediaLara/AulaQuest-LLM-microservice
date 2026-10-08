package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** #3985 — resultado del retiro de todo el material de un curso. */
class CourseRetirementTest {

  @Test
  void anEmptyCourseHasNothingToRetire() {
    assertThat(new CourseRetirement(0, 0).nothingToRetire()).isTrue();
    assertThat(new CourseRetirement(1, 0).nothingToRetire()).isFalse();
    assertThat(new CourseRetirement(0, 2).nothingToRetire()).isFalse();
  }

  @Test
  void negativeCountsAreRejected() {
    assertThatThrownBy(() -> new CourseRetirement(-1, 0))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new CourseRetirement(0, -1))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
