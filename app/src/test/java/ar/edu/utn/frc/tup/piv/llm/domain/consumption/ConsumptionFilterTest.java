package ar.edu.utn.frc.tup.piv.llm.domain.consumption;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class ConsumptionFilterTest {

  private static final Clock CLOCK =
      Clock.fixed(Instant.parse("2026-10-10T15:30:00Z"), ZoneOffset.UTC);

  private static ConsumptionFilter parse(String from, String to, String nonAi) {
    return ConsumptionFilter.parse(from, to, nonAi, CLOCK);
  }

  @Test
  void withoutParametersItIsTheMonthToDateWithoutCoursesWithoutAi() {
    var filter = parse(null, null, null);

    assertThat(filter.from()).isEqualTo(LocalDate.of(2026, 10, 1));
    assertThat(filter.to()).isEqualTo(LocalDate.of(2026, 10, 10));
    assertThat(filter.includeNonAi()).isFalse();
  }

  @Test
  void blankParametersAreTreatedAsAbsent() {
    var filter = parse("  ", "", " ");

    assertThat(filter.from()).isEqualTo(LocalDate.of(2026, 10, 1));
    assertThat(filter.includeNonAi()).isFalse();
  }

  @Test
  void explicitValuesAreUsedAndBothDaysAreInclusive() {
    var filter = parse("2026-09-01", "2026-09-30", "TRUE");

    assertThat(filter.includeNonAi()).isTrue();
    assertThat(filter.fromInstant()).isEqualTo(Instant.parse("2026-09-01T00:00:00Z"));
    assertThat(filter.toExclusiveInstant()).isEqualTo(Instant.parse("2026-10-01T00:00:00Z"));
  }

  @Test
  void onlyToDefaultsFromToTheStartOfThatMonth() {
    var filter = parse(null, "2026-08-20", "false");

    assertThat(filter.from()).isEqualTo(LocalDate.of(2026, 8, 1));
    assertThat(filter.to()).isEqualTo(LocalDate.of(2026, 8, 20));
  }

  @Test
  void aSingleDayRangeIsAllowed() {
    var filter = parse("2026-10-10", "2026-10-10", null);

    assertThat(filter.fromInstant()).isEqualTo(Instant.parse("2026-10-10T00:00:00Z"));
    assertThat(filter.toExclusiveInstant()).isEqualTo(Instant.parse("2026-10-11T00:00:00Z"));
  }

  @Test
  void anInvertedRangeIsRejectedNamingFrom() {
    assertThatThrownBy(() -> parse("2026-10-10", "2026-10-01", null))
        .isInstanceOf(InvalidConsumptionParameterException.class)
        .satisfies(e -> assertThat(((InvalidConsumptionParameterException) e).parameter()).isEqualTo("from"));
  }

  @Test
  void aFromAfterTodayWithoutToIsRejected() {
    assertThatThrownBy(() -> parse("2026-11-01", null, null))
        .isInstanceOf(InvalidConsumptionParameterException.class);
  }

  @Test
  void invalidDatesAreRejectedNamingTheParameter() {
    assertThatThrownBy(() -> parse("2026-13-01", null, null))
        .satisfies(e -> assertThat(((InvalidConsumptionParameterException) e).parameter()).isEqualTo("from"));
    assertThatThrownBy(() -> parse(null, "ayer", null))
        .satisfies(e -> assertThat(((InvalidConsumptionParameterException) e).parameter()).isEqualTo("to"));
  }

  @Test
  void aDateOutsideTheSupportedYearsIsRejectedNamingTheParameter() {
    assertThatThrownBy(() -> parse("1999-12-31", "2026-10-01", null))
        .isInstanceOf(InvalidConsumptionParameterException.class)
        .satisfies(e -> assertThat(((InvalidConsumptionParameterException) e).parameter()).isEqualTo("from"))
        .hasMessageContaining("2000")
        .hasMessageContaining("2100");
    assertThatThrownBy(() -> parse("2026-10-01", "+300000-01-01", null))
        .satisfies(e -> assertThat(((InvalidConsumptionParameterException) e).parameter()).isEqualTo("to"));
    assertThat(parse("2000-01-01", "2100-12-31", null).to()).isEqualTo(LocalDate.of(2100, 12, 31));
  }

  @Test
  void aNonBooleanIncludeNonAiIsRejected() {
    assertThatThrownBy(() -> parse(null, null, "si"))
        .isInstanceOf(InvalidConsumptionParameterException.class)
        .satisfies(
            e -> assertThat(((InvalidConsumptionParameterException) e).parameter()).isEqualTo("include_non_ai"))
        .hasMessageContaining("true o false");
  }
}
