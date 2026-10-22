package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.LocalDate;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.test.annotation.DirtiesContext;

/** Bordes UTC, calendarios ISO y períodos vacíos con consultas JDBC reales. */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class CourseConsumptionHttpCalendarIT extends AbstractCourseReportingHttpIT {
  @Autowired
  CourseConsumptionHttpCalendarIT(TestRestTemplate client) {
    super(client);
  }

  @Test
  void theFirstMidnightIsInclusiveAndTheMidnightAfterToIsExclusive() throws Exception {
    add(attempt("2024-09-30T23:59:59.999999Z").cost("10"));
    add(attempt("2024-10-01T00:00:00Z").cost("0.11"));
    add(attempt("2024-10-03T23:59:59.999999Z").cost("0.23"));
    add(attempt("2024-10-04T00:00:00Z").cost("20"));
    assertCost(report(""), "0.34");
    var points = report("/timeseries").path("points");
    assertThat(points).hasSize(3);
    assertCost(points.get(0), "0.11");
    assertCost(points.get(1), "0");
    assertCost(points.get(2), "0.23");
  }

  @Test
  void timestampOffsetsAreConvertedToUtcBeforeSelectingADay() throws Exception {
    add(attempt("2024-10-02T23:30:00-03:00").cost("0.11"));
    add(attempt("2024-10-03T00:30:00+02:00").cost("0.23"));
    var points = report("/timeseries").path("points");
    assertCost(points.get(1), "0.23");
    assertCost(points.get(2), "0.11");
    assertThat(points.get(1).path("period_start").asText()).isEqualTo("2024-10-02");
    assertThat(points.get(2).path("period_start").asText()).isEqualTo("2024-10-03");
  }

  @Test
  void anIsoWeekCanStartInThePreviousYearWithoutReadingOutsideTheRequestedRange() throws Exception {
    add(attempt("2020-12-27T23:59:59Z").cost("90"));
    add(attempt("2020-12-31T12:00:00Z").cost("0.11"));
    add(attempt("2021-01-01T12:00:00Z").cost("0.23"));
    add(attempt("2021-01-04T00:00:00Z").cost("80"));
    var series = report("/timeseries", range("2020-12-31", "2021-01-01", "week"));
    assertThat(series.path("timezone").asText()).isEqualTo("UTC");
    assertThat(series.path("points")).hasSize(1);
    var point = series.path("points").get(0);
    assertPeriod(point, "2020-12-28", "2021-01-03");
    assertThat(point.path("calls").asInt()).isEqualTo(2);
    assertCost(point, "0.34");
  }

  @Test
  void mondayStartsANewIsoBucketAndSundayClosesThePreviousOne() throws Exception {
    add(attempt("2024-10-06T23:59:59Z").cost("0.11"));
    add(attempt("2024-10-07T00:00:00Z").cost("0.23"));
    var points = report("/timeseries", range("2024-10-06", "2024-10-07", "week")).path("points");
    assertThat(points).hasSize(2);
    assertPeriod(points.get(0), "2024-09-30", "2024-10-06");
    assertPeriod(points.get(1), "2024-10-07", "2024-10-13");
    assertCost(points.get(0), "0.11");
    assertCost(points.get(1), "0.23");
  }

  @Test
  void monthlyBucketsExposeCalendarLimitsButOnlySumTheRequestedDays() throws Exception {
    add(attempt("2024-01-01T12:00:00Z").cost("50"));
    add(attempt("2024-01-31T23:59:59Z").cost("0.11"));
    add(attempt("2024-02-01T00:00:00Z").cost("0.23"));
    add(attempt("2024-02-29T12:00:00Z").cost("60"));
    var points = report("/timeseries", range("2024-01-31", "2024-02-01", "month")).path("points");
    assertThat(points).hasSize(2);
    assertPeriod(points.get(0), "2024-01-01", "2024-01-31");
    assertPeriod(points.get(1), "2024-02-01", "2024-02-29");
    assertCost(points.get(0), "0.11");
    assertCost(points.get(1), "0.23");
  }

  @Test
  void leapDayAppearsExactlyOnceBetweenFebruaryAndMarch() throws Exception {
    add(attempt("2024-02-29T12:00:00Z").cost("0.19"));
    var points = report("/timeseries", range("2024-02-28", "2024-03-01", "day")).path("points");
    assertThat(points).hasSize(3);
    assertPeriod(points.get(0), "2024-02-28", "2024-02-28");
    assertPeriod(points.get(1), "2024-02-29", "2024-02-29");
    assertPeriod(points.get(2), "2024-03-01", "2024-03-01");
    assertCost(points.get(1), "0.19");
  }

  @ParameterizedTest
  @CsvSource({"2024-03-10,2024-03-11", "2024-11-03,2024-11-04"})
  void daylightSavingChangesElsewhereDoNotCreateMissingOrRepeatedUtcDays(String from, String to) throws Exception {
    add(attempt(from + "T00:00:00Z"));
    add(attempt(to + "T23:59:59Z"));
    var points = report("/timeseries", range(from, to, "day")).path("points");
    assertThat(points).hasSize(2);
    assertPeriod(points.get(0), from, from);
    assertPeriod(points.get(1), to, to);
    assertThat(points.get(0).path("calls").asInt()).isEqualTo(1);
    assertThat(points.get(1).path("calls").asInt()).isEqualTo(1);
  }

  @Test
  void aLeapYearWith366InclusiveDaysIsAcceptedAndContainsEveryDay() throws Exception {
    add(attempt("2024-01-01T00:00:00Z"));
    add(attempt("2024-12-31T23:59:59Z"));
    var points = report("/timeseries", range("2024-01-01", "2024-12-31", "day")).path("points");
    assertThat(points).hasSize(366);
    LocalDate expected = LocalDate.of(2024, 1, 1);
    for (JsonNode point : points) {
      assertPeriod(point, expected.toString(), expected.toString());
      expected = expected.plusDays(1);
    }
    assertThat(points.get(0).path("calls").asInt()).isEqualTo(1);
    assertThat(points.get(365).path("calls").asInt()).isEqualTo(1);
  }

  @ParameterizedTest
  @CsvSource({"day,3", "week,1", "month,1"})
  void anEmptyRangeStillReturnsTheCompleteRequestedCalendar(String granularity, int size) throws Exception {
    var series = report("/timeseries", range(FROM, TO, granularity));
    assertThat(series.path("points")).hasSize(size);
    for (JsonNode point : series.path("points")) {
      assertThat(point.path("calls").asInt()).isZero();
      assertThat(point.path("tokens_in").asInt()).isZero();
      assertThat(point.path("tokens_out").asInt()).isZero();
      assertCost(point, "0");
      assertThat(point.path("is_partial").asBoolean()).isFalse();
    }
  }

  @Test
  void anExplicitToWithNoFromDefaultsToTheBeginningOfThatMonth() throws Exception {
    add(attempt("2024-09-30T12:00:00Z").cost("99"));
    add(attempt("2024-10-01T12:00:00Z").cost("0.17"));
    var summary = report("", Map.of("to", "2024-10-03"));
    assertThat(summary.path("period").path("from").asText()).isEqualTo("2024-10-01");
    assertThat(summary.path("period").path("to").asText()).isEqualTo("2024-10-03");
    assertCost(summary, "0.17");
  }

  @Test
  void futureBucketsAreMarkedPartialWithoutInventingConsumption() throws Exception {
    var points = report("/timeseries", range("2100-01-01", "2100-01-02", "day")).path("points");
    assertThat(points).hasSize(2);
    for (JsonNode point : points) {
      assertThat(point.path("is_partial").asBoolean()).isTrue();
      assertThat(point.path("calls").asInt()).isZero();
    }
  }

  private static Map<String, String> range(String from, String to, String granularity) {
    return Map.of("from", from, "to", to, "granularity", granularity);
  }

  private static void assertPeriod(JsonNode point, String start, String end) {
    assertThat(point.path("period_start").asText()).isEqualTo(start);
    assertThat(point.path("period_end").asText()).isEqualTo(end);
  }
}
