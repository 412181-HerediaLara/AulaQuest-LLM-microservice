package ar.edu.utn.frc.tup.piv.llm.domain.consumption;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class UserQueryTest {

  private static final String COURSE = "c0a80101-0000-4000-8000-000000000001";

  @Test
  void onlyTheRoleIsRequiredAndTheRestHasDefaults() {
    var query = UserQuery.parse("student", null, null, null, null);

    assertThat(query.role()).isEqualTo(ConsumptionRole.STUDENT);
    assertThat(query.courseCohortId()).isNull();
    assertThat(query.includeNonAi()).isFalse();
    assertThat(query.page()).isZero();
    assertThat(query.size()).isEqualTo(UserQuery.DEFAULT_SIZE);
    assertThat(query.offset()).isZero();
  }

  @Test
  void everyParameterIsRead() {
    var query = UserQuery.parse(" PROFESSOR ", COURSE, "true", "3", "50");

    assertThat(query.role()).isEqualTo(ConsumptionRole.PROFESSOR);
    assertThat(query.courseCohortId()).isEqualTo(UUID.fromString(COURSE));
    assertThat(query.includeNonAi()).isTrue();
    assertThat(query.offset()).isEqualTo(150);
  }

  @ParameterizedTest
  @NullAndEmptySource
  @ValueSource(strings = {" ", "TEACHER", "admin"})
  void aMissingOrUnknownRoleIsRejected(String role) {
    assertThatThrownBy(() -> UserQuery.parse(role, null, null, null, null))
        .isInstanceOfSatisfying(
            InvalidConsumptionParameterException.class,
            exception -> assertThat(exception.parameter()).isEqualTo("role"));
  }

  @Test
  void theSizeIsCappedAtOneHundred() {
    assertThat(UserQuery.parse("STUDENT", null, null, null, "100").size()).isEqualTo(100);
    assertThatThrownBy(() -> UserQuery.parse("STUDENT", null, null, null, "101"))
        .isInstanceOf(InvalidConsumptionParameterException.class)
        .hasMessageContaining("100");
    assertThatThrownBy(() -> UserQuery.parse("STUDENT", null, null, null, "0"))
        .isInstanceOf(InvalidConsumptionParameterException.class);
  }

  @Test
  void aNegativePageOrTextThatIsNotANumberIsRejected() {
    assertThatThrownBy(() -> UserQuery.parse("STUDENT", null, null, "-1", null))
        .isInstanceOf(InvalidConsumptionParameterException.class);
    assertThatThrownBy(() -> UserQuery.parse("STUDENT", null, null, "uno", null))
        .isInstanceOfSatisfying(
            InvalidConsumptionParameterException.class,
            exception -> assertThat(exception.parameter()).isEqualTo("page"));
    assertThatThrownBy(() -> UserQuery.parse("STUDENT", null, null, null, "mucho"))
        .isInstanceOfSatisfying(
            InvalidConsumptionParameterException.class,
            exception -> assertThat(exception.parameter()).isEqualTo("size"));
  }

  @Test
  void aCourseThatIsNotAUuidIsRejected() {
    assertThatThrownBy(() -> UserQuery.parse("STUDENT", "no-es-uuid", null, null, null))
        .isInstanceOfSatisfying(
            InvalidConsumptionParameterException.class,
            exception -> assertThat(exception.parameter()).isEqualTo("course_cohort_id"));
  }
}
