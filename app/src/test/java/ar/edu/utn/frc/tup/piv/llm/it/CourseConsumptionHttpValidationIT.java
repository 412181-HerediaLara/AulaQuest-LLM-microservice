package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.test.annotation.DirtiesContext;

/** Parámetros públicos y ProblemDetail, atravesando binding MVC por HTTP. */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class CourseConsumptionHttpValidationIT extends AbstractCourseReportingHttpIT {
  @Autowired
  CourseConsumptionHttpValidationIT(TestRestTemplate client) {
    super(client);
  }

  @ParameterizedTest
  @CsvSource({"from,not-a-date", "from,2024-02-30", "from,1999-12-31", "to,2101-01-01",
      "from,2024-10-04", "include_non_ai,yes", "include_non_ai,1", "include_non_ai,null",
      "domain,not_a_domain", "provider,unsafe/provider", "provider,_prefix", "provider,provider:port"})
  void invalidFiltersProduceAFieldSpecificProblemWithoutReadingConsumption(String parameter, String value)
      throws Exception {
    var params = new HashMap<>(dates());
    params.put(parameter, value);
    var response = get(base(), teacherHeaders(), params);
    var problem = body(response, 422);
    assertThat(response.getHeaders().getContentType().toString()).startsWith("application/problem+json");
    assertThat(problem.path("status").asInt()).isEqualTo(422);
    assertThat(problem.path("error").asText()).isEqualTo("invalid_parameter");
    assertThat(problem.path("type").asText()).isEqualTo("urn:tpi:llm:problem:invalid-parameter");
    assertThat(problem.path("parameter").asText()).isEqualTo(parameter);
    assertThat(problem.path("instance").asText()).isEqualTo(base());
    verify(queries, never()).byProvider(any());
    assertThat(audits("consumption.course.summary.queried")).isZero();
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "/domains", "/timeseries"})
  void a367DayQueryIsRejectedBeforeEveryAggregation(String suffix) throws Exception {
    var params = Map.of("from", "2024-01-01", "to", "2025-01-01", "granularity", "day");
    var problem = body(get(base() + suffix, teacherHeaders(), params), 422);
    assertThat(problem.path("parameter").asText()).isEqualTo("from");
    assertThat(problem.path("detail").asText()).contains("366");
    verify(queries, never()).byProvider(any());
    verify(queries, never()).byDomain(any());
    verify(queries, never()).timeseries(any(), any());
  }

  @ParameterizedTest
  @ValueSource(strings = {"hour", "year", "daily", "DAYLY", "0"})
  void unsupportedGranularitiesCannotSilentlyBecomeDaily(String value) throws Exception {
    var problem = body(get(base() + "/timeseries", teacherHeaders(),
        Map.of("from", FROM, "to", TO, "granularity", value)), 422);
    assertThat(problem.path("parameter").asText()).isEqualTo("granularity");
    verify(queries, never()).timeseries(any(), any());
    assertThat(audits("consumption.course.timeseries.queried")).isZero();
  }

  @Test
  void granularityIsMandatoryOnlyOnTheTimeSeriesEndpoint() throws Exception {
    body(get(base() + "/timeseries", teacherHeaders(), dates()), 422);
    body(get(base(), teacherHeaders(), dates()), 200);
    body(get(base() + "/domains", teacherHeaders(), dates()), 200);
  }

  @ParameterizedTest
  @ValueSource(strings = {"not-a-uuid", "null", "1234", "00000000-0000-0000-0000-invalidvalue"})
  void malformedCohortIdentifiersHaveTheirOwnParameterError(String identifier) throws Exception {
    var problem = body(get("/api/llm/courses/" + identifier + "/ai-consumption",
        teacherHeaders(), dates()), 422);
    assertThat(problem.path("parameter").asText()).isEqualTo("course_cohort_id");
    assertThat(problem.path("error").asText()).isEqualTo("invalid_parameter");
  }

  @Test
  void aProviderLongerThan64CharactersIsRejected() throws Exception {
    var problem = body(get(base(), teacherHeaders(),
        Map.of("from", FROM, "to", TO, "provider", "a".repeat(65))), 422);
    assertThat(problem.path("parameter").asText()).isEqualTo("provider");
  }

  @Test
  void a64CharacterProviderIsAValidEmptyFilterRatherThanAnUnknownProviderError() throws Exception {
    var summary = report("", Map.of("from", FROM, "to", TO, "provider", "a".repeat(64)));
    assertThat(summary.path("calls").asInt()).isZero();
    assertThat(summary.path("providers")).isEmpty();
    assertCost(summary, "0");
  }

  @ParameterizedTest
  @ValueSource(strings = {"vendor.protocol", "vendor-protocol", "vendor_protocol", "vendor123"})
  void validProviderSeparatorsRemainAccepted(String provider) throws Exception {
    add(attempt("2024-10-02T12:00:00Z").provider(provider));
    var summary = report("", Map.of("from", FROM, "to", TO, "provider", provider));
    assertThat(summary.path("calls").asInt()).isEqualTo(1);
    assertThat(summary.path("providers").get(0).path("provider").asText()).isEqualTo(provider);
  }

  @Test
  void emptyOptionalFiltersBehaveAsAbsentFilters() throws Exception {
    add(attempt("2024-10-02T12:00:00Z"));
    var summary = report("", Map.of("from", FROM, "to", TO, "provider", "", "domain", ""));
    assertThat(summary.path("calls").asInt()).isEqualTo(1);
    assertThat(summary.path("include_non_ai").asBoolean()).isFalse();
  }

  @Test
  void anExplicitFalseStillExcludesOnlyTheDisabledRows() throws Exception {
    add(attempt("2024-10-02T12:00:00Z").mode(false));
    add(attempt("2024-10-02T12:00:00Z").mode(null));
    var summary = report("", Map.of("from", FROM, "to", TO, "include_non_ai", "false"));
    assertThat(summary.path("calls").asInt()).isEqualTo(1);
  }

  @Test
  void anInjectionShapedProviderCannotChangeTheSqlCohortPredicate() throws Exception {
    add(attempt("2024-10-02T12:00:00Z").inCourse(otherCourse).cost("1000"));
    var response = get(base(), teacherHeaders(),
        Map.of("from", FROM, "to", TO, "provider", "x'OR'1'='1"));
    body(response, 422);
    assertThat(response.getBody()).doesNotContain("1000.0000", otherCourse.toString(), "stackTrace");
    verify(queries, never()).byProvider(any());
  }

  @ParameterizedTest
  @CsvSource({"2000-01-01,2000-01-01", "2100-12-31,2100-12-31"})
  void theDocumentedBoundaryYearsAreAccepted(String from, String to) throws Exception {
    var summary = report("", Map.of("from", from, "to", to));
    assertThat(summary.path("period").path("from").asText()).isEqualTo(from);
    assertThat(summary.path("period").path("to").asText()).isEqualTo(to);
  }
}
