package ar.edu.utn.frc.tup.piv.llm.domain.consumption;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class GranularityTest {

  @Test
  void parsesTheThreeValuesIgnoringCaseAndSpaces() {
    assertThat(Granularity.parse("day")).isEqualTo(Granularity.DAY);
    assertThat(Granularity.parse(" WEEK ")).isEqualTo(Granularity.WEEK);
    assertThat(Granularity.parse("Month")).isEqualTo(Granularity.MONTH);
    assertThat(Granularity.MONTH.wire()).isEqualTo("month");
  }

  @Test
  void aMissingGranularityIsRejectedNamingTheParameter() {
    assertThatThrownBy(() -> Granularity.parse(null))
        .isInstanceOf(InvalidConsumptionParameterException.class)
        .satisfies(e -> assertThat(((InvalidConsumptionParameterException) e).parameter()).isEqualTo("granularity"));
    assertThatThrownBy(() -> Granularity.parse("  "))
        .isInstanceOf(InvalidConsumptionParameterException.class);
  }

  @Test
  void anUnknownGranularityIsRejected() {
    assertThatThrownBy(() -> Granularity.parse("year"))
        .isInstanceOf(InvalidConsumptionParameterException.class)
        .hasMessageContaining("day, week o month");
  }

  @Test
  void weeksAreIsoMondayToSunday() {
    var saturday = LocalDate.of(2026, 10, 10);

    var start = Granularity.WEEK.start(saturday);

    assertThat(start).isEqualTo(LocalDate.of(2026, 10, 5));
    assertThat(Granularity.WEEK.end(start)).isEqualTo(LocalDate.of(2026, 10, 11));
    assertThat(Granularity.WEEK.next(start)).isEqualTo(LocalDate.of(2026, 10, 12));
    assertThat(Granularity.WEEK.start(LocalDate.of(2026, 10, 5))).isEqualTo(LocalDate.of(2026, 10, 5));
    assertThat(Granularity.WEEK.start(LocalDate.of(2026, 10, 11))).isEqualTo(LocalDate.of(2026, 10, 5));
  }

  @Test
  void monthsStartOnTheFirstAndEndOnTheirLastDayEvenInALeapYear() {
    var start = Granularity.MONTH.start(LocalDate.of(2028, 2, 17));

    assertThat(start).isEqualTo(LocalDate.of(2028, 2, 1));
    assertThat(Granularity.MONTH.end(start)).isEqualTo(LocalDate.of(2028, 2, 29));
    assertThat(Granularity.MONTH.next(LocalDate.of(2026, 12, 1))).isEqualTo(LocalDate.of(2027, 1, 1));
  }

  @Test
  void daysAreTheirOwnPeriod() {
    var day = LocalDate.of(2026, 10, 10);

    assertThat(Granularity.DAY.start(day)).isEqualTo(day);
    assertThat(Granularity.DAY.end(day)).isEqualTo(day);
    assertThat(Granularity.DAY.next(day)).isEqualTo(LocalDate.of(2026, 10, 11));
  }
}
