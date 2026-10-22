package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.test.annotation.DirtiesContext;

/** Contratos que consume una pantalla: tipos, ausencia de secretos y compatibilidad de vacíos. */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class CourseConsumptionHttpWireContractIT extends AbstractCourseReportingHttpIT {
  @Autowired
  CourseConsumptionHttpWireContractIT(TestRestTemplate client) {
    super(client);
  }

  @Test
  void summaryFieldsUseThePublishedSnakeCaseContractAndDecimalStrings() throws Exception {
    add(attempt("2024-10-02T12:00:00Z").tokens(7, 13).cost("1.23000000"));
    var response = get(base(), teacherHeaders(), dates());
    var value = body(response, 200);
    assertThat(response.getHeaders().getContentType().toString()).startsWith("application/json");
    assertThat(fields(value)).containsExactlyInAnyOrder("course_cohort_id", "period", "include_non_ai",
        "estimated", "calls", "tokens_in", "tokens_out", "cost_usd", "providers");
    assertThat(value.path("course_cohort_id").asText()).isEqualTo(course.toString());
    assertThat(value.path("calls").isIntegralNumber()).isTrue();
    assertThat(value.path("tokens_in").isIntegralNumber()).isTrue();
    assertThat(value.path("tokens_out").isIntegralNumber()).isTrue();
    assertThat(value.path("cost_usd").asText()).isEqualTo("1.2300");
    assertThat(value.path("estimated").isBoolean()).isTrue();
    assertThat(value.path("include_non_ai").isBoolean()).isTrue();
    assertPeriod(value);
  }

  @Test
  void aProviderItemExposesProtocolAndAggregatesWithoutCredentialOrStudentIdentifiers() throws Exception {
    add(attempt("2024-10-02T12:00:00Z"));
    var item = report("").path("providers").get(0);
    assertThat(fields(item)).containsExactlyInAnyOrder("provider", "calls", "tokens_in", "tokens_out", "cost_usd");
    assertThat(item.path("provider").asText()).isEqualTo("fake");
    assertThat(item.toString()).doesNotContain("credential", "user_id", "model", "secret", student.toString());
  }

  @Test
  void domainMeasuresAreFlatAndRemainReadableByTheExistingConsumptionComponents() throws Exception {
    add(attempt("2024-10-02T12:00:00Z").cost("0.12"));
    add(attempt("2024-10-02T12:00:01Z").cost("0.24").outcome("ERROR"));
    var value = report("/domains");
    assertThat(fields(value)).containsExactlyInAnyOrder("period", "include_non_ai", "estimated", "items");
    var item = value.path("items").get(0);
    assertThat(fields(item)).containsExactlyInAnyOrder("domain", "calls", "tokens_in", "tokens_out", "cost_usd",
        "avg_cost_per_call_usd", "errors", "error_rate_pct");
    assertThat(item.path("domain").asText()).isEqualTo("tutor");
    assertThat(item.path("avg_cost_per_call_usd").isTextual()).isTrue();
    assertThat(item.path("error_rate_pct").isTextual()).isTrue();
    assertThat(item.path("errors").isIntegralNumber()).isTrue();
    assertThat(item.path("avg_cost_per_call_usd").asText()).isEqualTo("0.1800");
    assertThat(item.path("error_rate_pct").asText()).isEqualTo("50.00");
  }

  @Test
  void anUnfilteredSeriesIncludesAnExplicitNullDomainAndCompletePointObjects() throws Exception {
    var value = report("/timeseries");
    assertThat(fields(value)).containsExactlyInAnyOrder("granularity", "timezone", "domain", "period",
        "include_non_ai", "estimated", "points");
    assertThat(value.has("domain")).isTrue();
    assertThat(value.path("domain").isNull()).isTrue();
    assertThat(value.path("timezone").asText()).isEqualTo("UTC");
    assertThat(value.path("granularity").asText()).isEqualTo("day");
    for (JsonNode point : value.path("points")) {
      assertThat(fields(point)).containsExactlyInAnyOrder("period_start", "period_end", "calls",
          "tokens_in", "tokens_out", "cost_usd", "is_partial");
      assertThat(point.path("is_partial").isBoolean()).isTrue();
      assertThat(point.path("cost_usd").asText()).isEqualTo("0.0000");
    }
  }

  @Test
  void aFilteredSeriesEchoesTheCanonicalDomainRatherThanTheProviderOrCohort() throws Exception {
    add(attempt("2024-10-02T12:00:00Z").domain("rag"));
    var value = report("/timeseries", Map.of("from", FROM, "to", TO, "domain", "rag", "granularity", "day"));
    assertThat(value.path("domain").asText()).isEqualTo("rag");
    assertThat(value.path("points").get(1).path("calls").asInt()).isEqualTo(1);
  }

  @Test
  void emptySummaryAndDomainResultsUseArraysInsteadOfNullOrSyntheticRows() throws Exception {
    var summary = report("");
    assertThat(summary.path("providers").isArray()).isTrue();
    assertThat(summary.path("providers")).isEmpty();
    assertThat(summary.path("calls").asInt()).isZero();
    assertThat(summary.path("cost_usd").asText()).isEqualTo("0.0000");
    var domains = report("/domains");
    assertThat(domains.path("items").isArray()).isTrue();
    assertThat(domains.path("items")).isEmpty();
    assertThat(domains.path("estimated").asBoolean()).isTrue();
  }

  @Test
  void aggregateReportsDoNotIntroducePerStudentOrGlobalFinancialData() throws Exception {
    add(attempt("2024-10-02T12:00:00Z").scope("USER"));
    String[] forbidden = {"student_id", "user_id", "credential_id", "credential_scope", "secret", "prompt",
        "assigned_by_user_id", "allocated_usd", "available_usd", "remaining_usd", "funds_usd"};
    for (String suffix : new String[]{"", "/domains", "/timeseries"}) {
      String document = report(suffix).toString();
      assertThat(document).doesNotContain(forbidden);
      assertThat(document).doesNotContain(student.toString(), teacher.toString());
    }
  }

  private static Set<String> fields(JsonNode node) {
    var result = new HashSet<String>();
    node.fieldNames().forEachRemaining(result::add);
    return result;
  }

  private static void assertPeriod(JsonNode value) {
    assertThat(fields(value.path("period"))).containsExactlyInAnyOrder("from", "to");
    assertThat(value.path("period").path("from").asText()).isEqualTo(FROM);
    assertThat(value.path("period").path("to").asText()).isEqualTo(TO);
  }
}
