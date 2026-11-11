package ar.edu.utn.frc.tup.piv.llm.domain.consumption;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;

/** El resumen de plataforma tiene las mismas cotas que el de una cohorte. */
class PlatformCreditQueryTest {
  private static final LocalDate START = LocalDate.of(2026, 1, 1);

  @Test
  void acceptsUpToAYearAndRejectsLongerRanges() {
    var query = new PlatformCreditQuery(new ConsumptionFilter(START, START.plusDays(365), false), Granularity.MONTH);
    assertThat(query.granularity()).isEqualTo(Granularity.MONTH);
    assertThatThrownBy(() -> new PlatformCreditQuery(new ConsumptionFilter(START, START.plusDays(366), false),
        Granularity.DAY)).isInstanceOf(InvalidConsumptionParameterException.class);
  }

  @Test
  void requiresAPeriodAndAGranularity() {
    var period = new ConsumptionFilter(START, START, false);
    assertThatThrownBy(() -> new PlatformCreditQuery(null, Granularity.DAY)).isInstanceOf(NullPointerException.class);
    assertThatThrownBy(() -> new PlatformCreditQuery(period, null)).isInstanceOf(NullPointerException.class);
  }
}
