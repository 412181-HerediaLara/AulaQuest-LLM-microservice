package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;

/** Oráculos aritméticos independientes para las tres proyecciones del mismo registro. */
class CourseConsumptionHttpAggregationIT extends AbstractCourseReportingHttpIT {
  @Autowired
  CourseConsumptionHttpAggregationIT(TestRestTemplate client) {
    super(client);
  }

  // Decisión del 2026-10-21 (OpenAPI 4.7.0): lo gastado con keys personales (USER) queda fuera
  // de los totales, del desglose, de dominios y de la evolución, y se informa aparte en personal_keys.
  @Test
  void summariesDomainsAndDaysConserveTheSamePhysicalCallsTokensAndCost() throws Exception {
    add(attempt("2024-10-01T12:00:00Z").tokens(11, 3).cost("0.11"));
    add(attempt("2024-10-02T12:00:00Z").domain("rag").provider("other").tokens(17, 5).cost("0.23"));
    add(attempt("2024-10-03T12:00:00Z").scope("USER").tokens(29, 7).cost("0.37"));
    var summary = report("");
    assertThat(summary.path("calls").asLong()).isEqualTo(2);
    assertThat(summary.path("tokens_in").asLong()).isEqualTo(28);
    assertThat(summary.path("tokens_out").asLong()).isEqualTo(8);
    assertCost(summary, "0.34");
    assertMeasuresSum(summary.path("providers"), 2, 28, 8, "0.34");
    assertMeasuresSum(report("/domains").path("items"), 2, 28, 8, "0.34");
    assertMeasuresSum(report("/timeseries").path("points"), 2, 28, 8, "0.34");
    var personal = summary.path("personal_keys");
    assertThat(personal.path("calls").asLong()).isEqualTo(1);
    assertThat(personal.path("tokens_in").asLong()).isEqualTo(29);
    assertThat(personal.path("tokens_out").asLong()).isEqualTo(7);
    assertCost(personal, "0.37");
  }

  @ParameterizedTest
  @ValueSource(strings = {"GLOBAL", "COURSE"})
  void credentialOwnershipNeverRemovesConsumptionAttributedToTheCohort(String scope) throws Exception {
    add(attempt("2024-10-02T12:00:00Z").scope(scope).cost("0.29"));
    add(attempt("2024-10-02T12:00:00Z").scope(scope).inCourse(otherCourse).cost("900.00"));
    var summary = report("");
    assertThat(summary.path("calls").asInt()).isEqualTo(1);
    assertCost(summary, "0.29");
    assertThat(summary.toString()).doesNotContain("900.0000", otherCourse.toString(), "credential_id");
    assertCost(report("/domains").path("items").get(0), "0.29");
    assertCost(report("/timeseries").path("points").get(1), "0.29");
    assertThat(summary.path("personal_keys").path("calls").asInt()).isZero();
  }

  @Test
  void aPersonalKeyOfTheCohortIsReportedApartAndOtherCohortsNeverLeakIntoIt() throws Exception {
    add(attempt("2024-10-02T12:00:00Z").scope("USER").cost("0.29"));
    add(attempt("2024-10-02T12:00:00Z").scope("USER").inCourse(otherCourse).cost("900.00"));
    var summary = report("");
    assertThat(summary.path("calls").asInt()).isZero();
    assertCost(summary, "0");
    assertThat(summary.path("personal_keys").path("calls").asInt()).isEqualTo(1);
    assertCost(summary.path("personal_keys"), "0.29");
    assertThat(summary.toString()).doesNotContain("900.0000", otherCourse.toString(), "credential_id");
    assertThat(report("/domains").path("items")).isEmpty();
    assertMeasuresSum(report("/timeseries").path("points"), 0, 0, 0, "0");
  }

  @Test
  void unassignedCallsAndCallsOfOtherCohortsCannotLeakIntoAnyProjection() throws Exception {
    add(attempt("2024-10-02T12:00:00Z").cost("0.17"));
    add(attempt("2024-10-02T12:00:00Z").inCourse(null).cost("111.00"));
    add(attempt("2024-10-02T12:00:00Z").inCourse(otherCourse).cost("222.00"));
    assertCost(report(""), "0.17");
    assertMeasuresSum(report("/domains").path("items"), 1, 100, 20, "0.17");
    assertMeasuresSum(report("/timeseries").path("points"), 1, 100, 20, "0.17");
  }

  @Test
  void unknownAiModeIsNotSilentlyTreatedAsExplicitlyDisabled() throws Exception {
    add(attempt("2024-10-02T12:00:00Z").mode(true).cost("0.10"));
    add(attempt("2024-10-02T12:00:00Z").mode(null).cost("0.20"));
    add(attempt("2024-10-02T12:00:00Z").mode(false).cost("0.40"));
    assertThat(report("").path("calls").asInt()).isEqualTo(2);
    assertCost(report(""), "0.30");
    var all = report("", Map.of("from", FROM, "to", TO, "include_non_ai", "true"));
    assertThat(all.path("calls").asInt()).isEqualTo(3);
    assertCost(all, "0.70");
    assertThat(all.path("include_non_ai").asBoolean()).isTrue();
  }

  @Test
  void partialTokenCountsAndUnknownCostsKeepAllPhysicalAttempts() throws Exception {
    add(attempt("2024-10-02T12:00:00Z").tokens(7, null).cost(null));
    add(attempt("2024-10-02T12:00:00Z").tokens(null, 13).cost("0.23"));
    add(attempt("2024-10-02T12:00:00Z").tokens(null, null).cost(null));
    var summary = report("");
    assertThat(summary.path("calls").asInt()).isEqualTo(3);
    assertThat(summary.path("tokens_in").asInt()).isEqualTo(7);
    assertThat(summary.path("tokens_out").asInt()).isEqualTo(13);
    assertCost(summary, "0.23");
    assertThat(summary.path("estimated").asBoolean()).isTrue();
    assertThat(jdbc.queryForObject("select count(*) from llm.ai_call_log where course_cohort_id=?"
        + " and cost_usd is null", Integer.class, course)).isEqualTo(2);
  }

  @Test
  void noKnownCostDoesNotTurnTheReportIntoAFinancialBalanceOrAFreeGuarantee() throws Exception {
    add(attempt("2024-10-02T12:00:00Z").cost(null));
    var summary = report("");
    assertCost(summary, "0");
    assertThat(summary.path("calls").asInt()).isEqualTo(1);
    assertThat(summary.path("estimated").asBoolean()).isTrue();
    assertThat(summary.toString()).doesNotContain("available_usd", "remaining_usd", "allocated_usd",
        "funds_usd", "user_id", "credential_scope", "synthetic-http");
  }

  @Test
  void fractionalCostsAreSummedBeforeThePublicFourDecimalFormatting() throws Exception {
    add(attempt("2024-10-02T12:00:00Z").cost("0.00004900"));
    add(attempt("2024-10-02T12:00:00Z").cost("0.00004900"));
    assertCost(report(""), "0.0001");
    assertCost(report("/domains").path("items").get(0), "0.0001");
    assertCost(report("/timeseries").path("points").get(1), "0.0001");
    assertThat(jdbc.queryForObject("select sum(cost_usd) from llm.ai_call_log where course_cohort_id=?",
        BigDecimal.class, course)).isEqualByComparingTo("0.00009800");
  }

  @Test
  void aFailedPrincipalAndItsSuccessfulBackupCountAsTwoPhysicalAttempts() throws Exception {
    add(attempt("2024-10-02T12:00:00Z").outcome("ERROR").cost("0.03"));
    add(attempt("2024-10-02T12:00:01Z").scope("COURSE").cost("0.07"));
    var summary = report("");
    assertThat(summary.path("calls").asInt()).isEqualTo(2);
    assertCost(summary, "0.10");
    var domain = report("/domains").path("items").get(0);
    assertThat(domain.path("errors").asInt()).isEqualTo(1);
    assertThat(domain.path("error_rate_pct").asText()).isEqualTo("50.00");
  }

  @Test
  void combinedProviderAndDomainFiltersApplyToSummaryDomainsAndTimeseries() throws Exception {
    add(attempt("2024-10-02T12:00:00Z").domain("rag").cost("0.11"));
    add(attempt("2024-10-02T12:00:00Z").domain("rag").provider("other").cost("0.23"));
    add(attempt("2024-10-02T12:00:00Z").domain("tutor").cost("0.37"));
    var filters = Map.of("from", FROM, "to", TO, "provider", "FAKE", "domain", "rag", "granularity", "day");
    assertCost(report("", filters), "0.11");
    var domains = report("/domains", filters).path("items");
    assertThat(domains).hasSize(1);
    assertThat(domains.get(0).path("domain").asText()).isEqualTo("rag");
    assertMeasuresSum(domains, 1, 100, 20, "0.11");
    assertMeasuresSum(report("/timeseries", filters).path("points"), 1, 100, 20, "0.11");
  }

  @Test
  void providersAreOrderedByCostThenNameWithoutMixingTheirCounters() throws Exception {
    add(attempt("2024-10-02T12:00:00Z").provider("zeta").cost("0.20"));
    add(attempt("2024-10-02T12:00:00Z").provider("alpha").tokens(7, 3).cost("0.20"));
    add(attempt("2024-10-02T12:00:00Z").provider("largest").cost("0.70"));
    var providers = report("").path("providers");
    assertThat(providers).hasSize(3);
    assertThat(providers.get(0).path("provider").asText()).isEqualTo("largest");
    assertThat(providers.get(1).path("provider").asText()).isEqualTo("alpha");
    assertThat(providers.get(2).path("provider").asText()).isEqualTo("zeta");
    assertThat(providers.get(1).path("tokens_in").asInt()).isEqualTo(7);
    assertThat(providers.get(1).path("tokens_out").asInt()).isEqualTo(3);
  }

  private void assertMeasuresSum(JsonNode rows, long calls, long input, long output, String cost) {
    long actualCalls = 0;
    long actualInput = 0;
    long actualOutput = 0;
    BigDecimal actualCost = BigDecimal.ZERO;
    for (JsonNode row : rows) {
      actualCalls += row.path("calls").asLong();
      actualInput += row.path("tokens_in").asLong();
      actualOutput += row.path("tokens_out").asLong();
      actualCost = actualCost.add(new BigDecimal(row.path("cost_usd").asText()));
    }
    assertThat(actualCalls).isEqualTo(calls);
    assertThat(actualInput).isEqualTo(input);
    assertThat(actualOutput).isEqualTo(output);
    assertThat(actualCost).isEqualByComparingTo(cost);
  }
}
