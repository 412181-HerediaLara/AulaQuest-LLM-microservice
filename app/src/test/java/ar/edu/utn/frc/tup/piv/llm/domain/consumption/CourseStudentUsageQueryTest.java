package ar.edu.utn.frc.tup.piv.llm.domain.consumption;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CourseStudentUsageQueryTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final ConsumptionFilter FILTER =
      new ConsumptionFilter(LocalDate.of(2026, 10, 1), LocalDate.of(2026, 10, 3), false);

  @Test
  void withoutPageOrSizeItAsksForTheFirstPageWithTheDefaultSize() {
    var query = CourseStudentUsageQuery.parse(COURSE, FILTER, null, " ");

    assertThat(query.page()).isZero();
    assertThat(query.size()).isEqualTo(UserQuery.DEFAULT_SIZE);
    assertThat(query.offset()).isZero();
  }

  @Test
  void theOffsetSkipsTheRowsOfThePreviousPages() {
    assertThat(CourseStudentUsageQuery.parse(COURSE, FILTER, "3", "25").offset()).isEqualTo(75);
  }

  @Test
  void theSizeIsCappedAtOneHundred() {
    assertThat(CourseStudentUsageQuery.parse(COURSE, FILTER, "0", "100").size()).isEqualTo(100);
    assertThatThrownBy(() -> CourseStudentUsageQuery.parse(COURSE, FILTER, "0", "101"))
        .isInstanceOf(InvalidConsumptionParameterException.class);
    assertThatThrownBy(() -> CourseStudentUsageQuery.parse(COURSE, FILTER, "0", "0"))
        .isInstanceOf(InvalidConsumptionParameterException.class);
  }

  @Test
  void aNegativePageOrANonNumericValueIsRejected() {
    assertThatThrownBy(() -> CourseStudentUsageQuery.parse(COURSE, FILTER, "-1", null))
        .isInstanceOf(InvalidConsumptionParameterException.class);
    assertThatThrownBy(() -> CourseStudentUsageQuery.parse(COURSE, FILTER, "x", null))
        .isInstanceOf(InvalidConsumptionParameterException.class);
    assertThatThrownBy(() -> CourseStudentUsageQuery.parse(COURSE, FILTER, null, "1.5"))
        .isInstanceOf(InvalidConsumptionParameterException.class);
  }
}
