package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.test.annotation.DirtiesContext;

/** Volumen y conservación numérica; no fija tiempos sensibles al equipo de CI. */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class CourseConsumptionHttpVolumeIT extends AbstractCourseReportingHttpIT {
  @Autowired
  CourseConsumptionHttpVolumeIT(TestRestTemplate client) {
    super(client);
  }

  @Test
  void tokenTotalsBeyond32BitsRemainPositiveAndEqualAcrossAllViews() throws Exception {
    for (int index = 0; index < 3; index++) {
      add(attempt("2024-10-02T12:00:00Z").tokens(Integer.MAX_VALUE, Integer.MAX_VALUE));
    }
    long expected = 3L * Integer.MAX_VALUE;
    var summary = report("");
    assertThat(summary.path("tokens_in").asLong()).isEqualTo(expected);
    assertThat(summary.path("tokens_out").asLong()).isEqualTo(expected);
    var domain = report("/domains").path("items").get(0);
    assertThat(domain.path("tokens_in").asLong()).isEqualTo(expected);
    var point = report("/timeseries").path("points").get(1);
    assertThat(point.path("tokens_out").asLong()).isEqualTo(expected);
  }

  @Test
  void manyPhysicalRowsDoNotTurnIntoAnImplicitPageOfOnlyTheFirstHundred() throws Exception {
    for (int index = 0; index < 137; index++) {
      add(attempt("2024-10-02T12:00:00Z").tokens(3, 2).cost("0.00010000"));
    }
    var summary = report("");
    assertThat(summary.path("calls").asInt()).isEqualTo(137);
    assertThat(summary.path("tokens_in").asInt()).isEqualTo(411);
    assertThat(summary.path("tokens_out").asInt()).isEqualTo(274);
    assertCost(summary, "0.0137");
    assertThat(report("/domains").path("items").get(0).path("calls").asInt()).isEqualTo(137);
    assertThat(report("/timeseries").path("points").get(1).path("calls").asInt()).isEqualTo(137);
  }

  @Test
  void aBusyForeignCohortDoesNotChangeAnAuthorizedCohortTotal() throws Exception {
    add(attempt("2024-10-02T12:00:00Z").cost("0.17"));
    for (int index = 0; index < 113; index++) {
      add(attempt("2024-10-02T12:00:00Z").inCourse(otherCourse).cost("9.00"));
    }
    var summary = report("");
    assertThat(summary.path("calls").asInt()).isEqualTo(1);
    assertCost(summary, "0.17");
    var domain = report("/domains").path("items").get(0);
    assertThat(domain.path("calls").asInt()).isEqualTo(1);
    assertCost(domain, "0.17");
  }

  @Test
  void oneCostlyOutlierDoesNotDisappearWhenMixedWithManyUnknownCosts() throws Exception {
    for (int index = 0; index < 101; index++) {
      add(attempt("2024-10-02T12:00:00Z").cost(null).tokens(null, null));
    }
    add(attempt("2024-10-02T12:00:00Z").cost("0.12345678").tokens(7, 13));
    var summary = report("");
    assertThat(summary.path("calls").asInt()).isEqualTo(102);
    assertThat(summary.path("tokens_in").asInt()).isEqualTo(7);
    assertThat(summary.path("tokens_out").asInt()).isEqualTo(13);
    assertCost(summary, "0.1235");
    assertThat(jdbc.queryForObject("select count(*) from llm.ai_call_log where course_cohort_id=? and cost_usd is null",
        Integer.class, course)).isEqualTo(101);
    assertThat(jdbc.queryForObject("select sum(cost_usd) from llm.ai_call_log where course_cohort_id=?",
        BigDecimal.class, course)).isEqualByComparingTo("0.12345678");
  }

  @Test
  void validOutcomeAndOkOutcomeDoNotInflateTheDomainErrorRate() throws Exception {
    for (String outcome : new String[]{"OK", "VALID", "ERROR"}) {
      add(attempt("2024-10-02T12:00:00Z").outcome(outcome));
    }
    var item = report("/domains").path("items").get(0);
    assertThat(item.path("calls").asInt()).isEqualTo(3);
    assertThat(item.path("errors").asInt()).isEqualTo(1);
    assertThat(item.path("error_rate_pct").asText()).isEqualTo("33.33");
  }

  @Test
  void providerFiltersDoNotMergeTwoDifferentProtocolsWithSimilarNames() throws Exception {
    add(attempt("2024-10-02T12:00:00Z").provider("fake").cost("0.11"));
    add(attempt("2024-10-02T12:00:00Z").provider("fake-extra").cost("0.23"));
    var summary = report("", Map.of("from", FROM, "to", TO, "provider", "fake"));
    assertThat(summary.path("providers")).hasSize(1);
    assertThat(summary.path("calls").asInt()).isEqualTo(1);
    assertCost(summary, "0.11");
  }
}
