package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.ConsumptionPoint;
import ar.edu.utn.frc.tup.piv.llm.application.model.ConsumptionTotals;
import ar.edu.utn.frc.tup.piv.llm.application.model.PeriodConsumption;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseConsumptionQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.UserConsumptionAuditPort;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.ConsumptionFilter;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.CourseConsumptionQuery;
import ar.edu.utn.frc.tup.piv.llm.domain.consumption.Granularity;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Política temporal determinista para períodos actuales, futuros y cambios de zona del servidor. */
class CourseConsumptionTemporalPolicyTest {
  private final CourseConsumptionQueryPort queries = mock(CourseConsumptionQueryPort.class);
  private final UserConsumptionAuditPort audit = mock(UserConsumptionAuditPort.class);
  private final CallerIdentity actor = CallerIdentity.ofUser(UUID.randomUUID(), "calendar-test", null);

  @ParameterizedTest
  @CsvSource({"Pacific/Kiritimati", "America/Los_Angeles", "UTC"})
  void theCurrentDayIsUtcEvenWhenTheClockUsesAnotherZone(String zone) {
    var service = service("2024-10-02T00:30:00Z", zone);
    when(queries.timeseries(any(), any())).thenReturn(List.of());
    var points = service.timeseries(query("2024-10-01", "2024-10-03"), Granularity.DAY, actor);
    assertThat(points).extracting(ConsumptionPoint::partial).containsExactly(false, true, true);
    assertThat(points).extracting(ConsumptionPoint::periodStart).containsExactly(
        LocalDate.of(2024, 10, 1), LocalDate.of(2024, 10, 2), LocalDate.of(2024, 10, 3));
  }

  @Test
  void aWeekEndingTodayIsStillPartialUntilTheUtcDayFinishes() {
    var service = service("2024-10-06T23:59:59Z", "UTC");
    when(queries.timeseries(any(), any())).thenReturn(List.of());
    var points = service.timeseries(query("2024-09-29", "2024-10-07"), Granularity.WEEK, actor);
    assertThat(points).hasSize(3);
    assertThat(points).extracting(ConsumptionPoint::partial).containsExactly(false, true, true);
    assertThat(points.get(1).periodEnd()).isEqualTo(LocalDate.of(2024, 10, 6));
  }

  @Test
  void theSameWeekBecomesCompleteAtTheNextMondayMidnightUtc() {
    var service = service("2024-10-07T00:00:00Z", "Pacific/Kiritimati");
    when(queries.timeseries(any(), any())).thenReturn(List.of());
    var points = service.timeseries(query("2024-09-29", "2024-10-07"), Granularity.WEEK, actor);
    assertThat(points).extracting(ConsumptionPoint::partial).containsExactly(false, false, true);
  }

  @Test
  void theLastDayOfTheMonthDoesNotPrematurelyMarkTheMonthAsComplete() {
    var service = service("2024-02-29T23:59:59Z", "UTC");
    when(queries.timeseries(any(), any())).thenReturn(List.of());
    var points = service.timeseries(query("2024-01-31", "2024-03-01"), Granularity.MONTH, actor);
    assertThat(points).extracting(ConsumptionPoint::partial).containsExactly(false, true, true);
    assertThat(points.get(1).periodEnd()).isEqualTo(LocalDate.of(2024, 2, 29));
  }

  @Test
  void aCompletedLeapMonthBecomesFinalOnMarchFirstUtc() {
    var service = service("2024-03-01T00:00:00Z", "America/Los_Angeles");
    when(queries.timeseries(any(), any())).thenReturn(List.of());
    var points = service.timeseries(query("2024-01-31", "2024-03-01"), Granularity.MONTH, actor);
    assertThat(points).extracting(ConsumptionPoint::partial).containsExactly(false, false, true);
  }

  @Test
  void historicalRowsKeepTheirAmountsWhenTheCalendarChangesFromPartialToFinal() {
    var total = new ConsumptionTotals(2, 7, 11, new BigDecimal("0.12345678"));
    when(queries.timeseries(any(), any())).thenReturn(List.of(
        new PeriodConsumption(LocalDate.of(2024, 2, 1), total)));
    var filter = query("2024-02-01", "2024-02-29");
    var partial = service("2024-02-29T23:59:59Z", "UTC").timeseries(filter, Granularity.MONTH, actor);
    var complete = service("2024-03-01T00:00:00Z", "UTC").timeseries(filter, Granularity.MONTH, actor);
    assertThat(partial.getFirst().partial()).isTrue();
    assertThat(complete.getFirst().partial()).isFalse();
    assertThat(partial.getFirst().totals()).isEqualTo(total);
    assertThat(complete.getFirst().totals()).isEqualTo(total);
  }

  @Test
  void sqlRowsNeedNotBeSortedForThePublicSeriesToRemainChronological() {
    var first = new ConsumptionTotals(1, 3, 5, new BigDecimal("0.11"));
    var last = new ConsumptionTotals(2, 7, 11, new BigDecimal("0.23"));
    when(queries.timeseries(any(), any())).thenReturn(List.of(
        new PeriodConsumption(LocalDate.of(2024, 10, 3), last),
        new PeriodConsumption(LocalDate.of(2024, 10, 1), first)));
    var points = service("2024-10-10T00:00:00Z", "UTC")
        .timeseries(query("2024-10-01", "2024-10-03"), Granularity.DAY, actor);
    assertThat(points.get(0).totals()).isEqualTo(first);
    assertThat(points.get(1).totals().calls()).isZero();
    assertThat(points.get(2).totals()).isEqualTo(last);
    assertThat(points).allMatch(point -> !point.partial());
  }

  @Test
  void theReturnedCalendarCannotBeMutatedByACaller() {
    when(queries.timeseries(any(), any())).thenReturn(List.of());
    var points = service("2024-10-10T00:00:00Z", "UTC")
        .timeseries(query("2024-10-01", "2024-10-03"), Granularity.DAY, actor);
    assertThatThrownBy(() -> points.removeFirst())
        .isInstanceOf(UnsupportedOperationException.class);
    assertThat(points).hasSize(3);
  }

  private CourseConsumptionService service(String instant, String zone) {
    return new CourseConsumptionService(queries, audit, new ObjectMapper(),
        Clock.fixed(Instant.parse(instant), ZoneId.of(zone)));
  }

  private static CourseConsumptionQuery query(String from, String to) {
    return new CourseConsumptionQuery(UUID.randomUUID(),
        new ConsumptionFilter(LocalDate.parse(from), LocalDate.parse(to), false), null, null);
  }
}
