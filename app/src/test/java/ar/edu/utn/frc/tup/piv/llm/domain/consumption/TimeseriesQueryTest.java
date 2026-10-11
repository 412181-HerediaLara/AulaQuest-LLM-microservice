package ar.edu.utn.frc.tup.piv.llm.domain.consumption;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class TimeseriesQueryTest {

  private static ConsumptionFilter range(String from, String to) {
    return new ConsumptionFilter(LocalDate.parse(from), LocalDate.parse(to), false);
  }

  @Test
  void aRangeOfExactlyTwelveMonthsIsAllowed() {
    var query = new TimeseriesQuery(range("2026-01-01", "2026-12-31"), Granularity.MONTH, null);

    assertThat(query.domain()).isNull();
    assertThat(query.granularity()).isEqualTo(Granularity.MONTH);
  }

  @Test
  void aRangeOneDayOverTwelveMonthsIsRejectedNamingTo() {
    assertThatThrownBy(() -> new TimeseriesQuery(range("2026-01-01", "2027-01-01"), Granularity.MONTH, null))
        .isInstanceOf(InvalidConsumptionParameterException.class)
        .satisfies(e -> assertThat(((InvalidConsumptionParameterException) e).parameter()).isEqualTo("to"))
        .hasMessageContaining("12 meses");
  }

  @Test
  void aRangeStartingMidMonthCountsTwelveMonthsFromThatDay() {
    assertThat(new TimeseriesQuery(range("2026-03-15", "2027-03-14"), Granularity.DAY, AiCallDomain.TUTOR).domain())
        .isEqualTo(AiCallDomain.TUTOR);
    assertThatThrownBy(() -> new TimeseriesQuery(range("2026-03-15", "2027-03-15"), Granularity.DAY, null))
        .isInstanceOf(InvalidConsumptionParameterException.class);
  }
}
