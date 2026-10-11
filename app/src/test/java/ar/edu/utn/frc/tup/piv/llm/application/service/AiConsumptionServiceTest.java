package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.ConsumptionPoint;
import ar.edu.utn.frc.tup.piv.llm.application.model.ConsumptionTotals;
import ar.edu.utn.frc.tup.piv.llm.application.model.DomainConsumption;
import ar.edu.utn.frc.tup.piv.llm.application.model.LatencyPercentiles;
import ar.edu.utn.frc.tup.piv.llm.application.model.ModelConsumption;
import ar.edu.utn.frc.tup.piv.llm.application.model.PeriodConsumption;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiConsumptionQueryPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.ConsumptionFilter;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.Granularity;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.TimeseriesQuery;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.UnknownConsumptionDomainException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

class AiConsumptionServiceTest {

  private static final ConsumptionFilter FILTER =
      new ConsumptionFilter(LocalDate.of(2026, 10, 1), LocalDate.of(2026, 10, 10), false);

  private final AiConsumptionQueryPort queries = mock(AiConsumptionQueryPort.class);
  private final AiConsumptionService service = new AiConsumptionService(queries, new java.math.BigDecimal("20"));

  private static DomainConsumption domain(String name, String cost) {
    return new DomainConsumption(name, new ConsumptionTotals(2, 10, 5, new BigDecimal(cost)), 1, 100);
  }

  @Test
  void domainsAreTheQueryResultWithoutReordering() {
    var expected = List.of(domain("evaluator", "3"), domain("tutor", "2"));
    when(queries.byDomain(FILTER)).thenReturn(expected);

    assertThat(service.domains(FILTER)).isEqualTo(expected);
  }

  @Test
  void theDetailJoinsTheDomainItsLatencyAndItsModels() {
    var models =
        List.of(
            new ModelConsumption(
                "acme", "m1", new ConsumptionTotals(2, 10, 5, BigDecimal.ONE), 0, 50));
    when(queries.byDomain(FILTER)).thenReturn(List.of(domain("evaluator", "3"), domain("tutor", "2")));
    when(queries.latency(FILTER, AiCallDomain.TUTOR)).thenReturn(new LatencyPercentiles(250, 385));
    when(queries.byModel(FILTER, AiCallDomain.TUTOR)).thenReturn(models);

    var detail = service.domain(FILTER, "TUTOR");

    assertThat(detail.domain().domain()).isEqualTo("tutor");
    assertThat(detail.domain().totals().costUsd()).isEqualByComparingTo("2");
    assertThat(detail.latency()).isEqualTo(new LatencyPercentiles(250, 385));
    assertThat(detail.models()).isEqualTo(models);
  }

  @Test
  void aKnownDomainWithoutCallsInTheRangeHasZerosInsteadOfFailing() {
    when(queries.byDomain(FILTER)).thenReturn(List.of(domain("tutor", "2")));
    when(queries.latency(any(), any())).thenReturn(new LatencyPercentiles(0, 0));
    when(queries.byModel(any(), any())).thenReturn(List.of());

    var detail = service.domain(FILTER, "rag");

    assertThat(detail.domain().domain()).isEqualTo("rag");
    assertThat(detail.domain().totals().calls()).isZero();
    assertThat(detail.domain().totals().costUsd()).isEqualByComparingTo(BigDecimal.ZERO);
    assertThat(detail.models()).isEmpty();
  }

  private static PeriodConsumption period(String start, String cost, long calls) {
    return new PeriodConsumption(
        LocalDate.parse(start), new ConsumptionTotals(calls, calls * 10, calls * 5, new BigDecimal(cost)));
  }

  @Test
  void theSeriesHasEveryPeriodOfTheRangeAndFillsTheEmptyOnesWithZeros() {
    var query =
        new TimeseriesQuery(
            new ConsumptionFilter(LocalDate.of(2026, 8, 20), LocalDate.of(2026, 10, 10), false),
            Granularity.MONTH,
            null);
    when(queries.timeseries(query))
        .thenReturn(List.of(period("2026-08-01", "1.5", 3), period("2026-10-01", "5", 10)));

    var points = service.timeseries(query, LocalDate.of(2026, 10, 10));

    assertThat(points).extracting(ConsumptionPoint::periodStart)
        .containsExactly(LocalDate.of(2026, 8, 1), LocalDate.of(2026, 9, 1), LocalDate.of(2026, 10, 1));
    assertThat(points).extracting(ConsumptionPoint::periodEnd)
        .containsExactly(LocalDate.of(2026, 8, 31), LocalDate.of(2026, 9, 30), LocalDate.of(2026, 10, 31));
    assertThat(points.get(1).totals().calls()).isZero();
    assertThat(points.get(1).totals().costUsd()).isEqualByComparingTo(BigDecimal.ZERO);
    assertThat(points.get(0).totals().calls()).isEqualTo(3);
  }

  @Test
  void onlyThePeriodsThatHaveNotFinishedAreMarkedPartial() {
    var query =
        new TimeseriesQuery(
            new ConsumptionFilter(LocalDate.of(2026, 9, 28), LocalDate.of(2026, 10, 10), false),
            Granularity.WEEK,
            null);
    when(queries.timeseries(query)).thenReturn(List.of());

    var points = service.timeseries(query, LocalDate.of(2026, 10, 10));

    assertThat(points).extracting(ConsumptionPoint::periodStart)
        .containsExactly(LocalDate.of(2026, 9, 28), LocalDate.of(2026, 10, 5));
    assertThat(points).extracting(ConsumptionPoint::partial).containsExactly(false, true);
  }

  @Test
  void aPeriodEndingTodayIsStillPartialAndOneEndedYesterdayIsNot() {
    var query =
        new TimeseriesQuery(
            new ConsumptionFilter(LocalDate.of(2026, 10, 9), LocalDate.of(2026, 10, 11), false),
            Granularity.DAY,
            null);
    when(queries.timeseries(query)).thenReturn(List.of());

    var points = service.timeseries(query, LocalDate.of(2026, 10, 10));

    assertThat(points).extracting(ConsumptionPoint::partial).containsExactly(false, true, true);
  }

  private static ConsumptionFilter range(String from, String to, boolean nonAi) {
    return new ConsumptionFilter(LocalDate.parse(from), LocalDate.parse(to), nonAi);
  }

  private void totalsAre(ConsumptionFilter filter, String cost, long calls) {
    when(queries.totals(filter)).thenReturn(new ConsumptionTotals(calls, calls * 10, calls * 5, new BigDecimal(cost)));
  }

  @Test
  void tenthDayWithFiveDollarsProjectsFifteenFiftyAndQuarterOfTheCeiling() {
    var monthToDate = range("2026-10-01", "2026-10-10", false);
    totalsAre(monthToDate, "5.00000000", 412);

    var summary = service.monthSummary(range("2026-10-01", "2026-10-10", false), LocalDate.of(2026, 10, 10));

    assertThat(summary.month()).isEqualTo(java.time.YearMonth.of(2026, 10));
    assertThat(summary.totals().calls()).isEqualTo(412);
    assertThat(summary.projectedCloseUsd()).isEqualByComparingTo("15.5");
    assertThat(summary.ceilingUsd()).isEqualByComparingTo("20");
    assertThat(summary.partial()).isTrue();
  }

  @Test
  void aFinishedMonthProjectsExactlyItsOwnCostAndIsNotPartial() {
    totalsAre(range("2026-09-01", "2026-09-30", false), "9.00000000", 100);

    var summary = service.monthSummary(range("2026-09-01", "2026-09-30", false), LocalDate.of(2026, 10, 10));

    assertThat(summary.month()).isEqualTo(java.time.YearMonth.of(2026, 9));
    assertThat(summary.projectedCloseUsd()).isEqualByComparingTo("9");
    assertThat(summary.partial()).isFalse();
  }

  @Test
  void aFutureEndDayIsClampedToTodaySoTheProjectionIsNotDiluted() {
    totalsAre(range("2026-10-01", "2026-10-10", false), "5.00000000", 10);

    var summary = service.monthSummary(range("2026-10-01", "2026-10-31", false), LocalDate.of(2026, 10, 10));

    assertThat(summary.projectedCloseUsd()).isEqualByComparingTo("15.5");
    verify(queries).totals(range("2026-10-01", "2026-10-10", false));
  }

  @Test
  void theMonthIsAlwaysMeasuredFromItsFirstDayWhateverTheStartOfTheFilter() {
    totalsAre(range("2026-10-01", "2026-10-10", true), "5.00000000", 10);

    service.monthSummary(range("2026-08-15", "2026-10-10", true), LocalDate.of(2026, 10, 10));

    verify(queries).totals(range("2026-10-01", "2026-10-10", true));
  }

  @Test
  void anEarlierEndDayInTheCurrentMonthProjectsFromThatDayAndStaysPartial() {
    totalsAre(range("2026-10-01", "2026-10-05", false), "5.00000000", 10);

    var summary = service.monthSummary(range("2026-10-01", "2026-10-05", false), LocalDate.of(2026, 10, 10));

    assertThat(summary.projectedCloseUsd()).isEqualByComparingTo("31");
    assertThat(summary.partial()).isTrue();
  }

  @Test
  void aFinishedMonthIsMeasuredWholeEvenIfTheFilterEndsEarlier() {
    totalsAre(range("2026-09-01", "2026-09-30", false), "9.00000000", 100);

    var summary = service.monthSummary(range("2026-09-01", "2026-09-05", false), LocalDate.of(2026, 10, 10));

    verify(queries).totals(range("2026-09-01", "2026-09-30", false));
    assertThat(summary.projectedCloseUsd()).isEqualByComparingTo("9");
    assertThat(summary.partial()).isFalse();
  }

  @Test
  void aMonthWithoutCallsProjectsZero() {
    totalsAre(range("2026-10-01", "2026-10-10", false), "0", 0);

    var summary = service.monthSummary(range("2026-10-01", "2026-10-10", false), LocalDate.of(2026, 10, 10));

    assertThat(summary.projectedCloseUsd()).isEqualByComparingTo(BigDecimal.ZERO);
  }

  @Test
  void anOptionalDomainIsNullWhenAbsentAndParsedWhenGiven() {
    assertThat(service.optionalDomain(null)).isNull();
    assertThat(service.optionalDomain("  ")).isNull();
    assertThat(service.optionalDomain("Tutor")).isEqualTo(AiCallDomain.TUTOR);
    assertThatThrownBy(() -> service.optionalDomain("nada"))
        .isInstanceOf(UnknownConsumptionDomainException.class);
  }

  @Test
  void aDomainOutsideTheClosedListIsUnknownAndNothingIsQueried() {
    assertThatThrownBy(() -> service.domain(FILTER, "crypto_mining"))
        .isInstanceOf(UnknownConsumptionDomainException.class)
        .hasMessageContaining("crypto_mining");

    verify(queries, org.mockito.Mockito.never()).byModel(any(), any());
  }
}
