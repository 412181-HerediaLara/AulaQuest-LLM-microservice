package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.annotation.DirtiesContext;

/** Auditoría persistida y fallos cerrados, sin desactivar el repositorio de consultas. */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class CourseConsumptionHttpAuditIT extends AbstractCourseReportingHttpIT {
  @Autowired
  CourseConsumptionHttpAuditIT(TestRestTemplate client) {
    super(client);
  }

  @ParameterizedTest
  @CsvSource({"summary,root", "domains,/domains", "timeseries,/timeseries"})
  void eachReadPersistsItsActionActorCorrelationAndNormalizedFilters(String operation, String suffix)
      throws Exception {
    String pathSuffix = "root".equals(suffix) ? "" : suffix;
    report(pathSuffix, Map.of("from", FROM, "to", TO, "provider", "FAKE", "domain", "rag",
        "include_non_ai", "true", "granularity", "week"));
    String action = "consumption.course." + operation + ".queried";
    var row = jdbc.queryForMap("select actor_user_id,request_id,traceparent,resource_type,details::text"
        + " from llm.audit_events where resource_id=? and action=?", course, action);
    assertThat(row.get("actor_user_id")).isEqualTo(teacher);
    assertThat(row.get("request_id")).isEqualTo(requestId);
    assertThat(row.get("traceparent")).isEqualTo(TRACE);
    assertThat(row.get("resource_type")).isEqualTo("ai-consumption-course");
    JsonNode details = json.readTree(row.get("details").toString());
    assertThat(details.path("course_cohort_id").asText()).isEqualTo(course.toString());
    assertThat(details.path("from").asText()).isEqualTo(FROM);
    assertThat(details.path("to").asText()).isEqualTo(TO);
    assertThat(details.path("provider").asText()).isEqualTo("fake");
    assertThat(details.path("domain").asText()).isEqualTo("rag");
    assertThat(details.path("include_non_ai").asBoolean()).isTrue();
    if ("timeseries".equals(operation)) {
      assertThat(details.path("granularity").asText()).isEqualTo("week");
    } else {
      assertThat(details.path("granularity").isNull()).isTrue();
    }
    assertThat(details.toString()).doesNotContain("prompt", "response", "secret", student.toString());
    assertThat(audits(action)).isEqualTo(1);
  }

  @Test
  void theAuditWriteHappensBeforeTheSqlSummaryRead() throws Exception {
    report("");
    var ordered = inOrder(audit, queries);
    ordered.verify(audit).record(eq("consumption.course.summary.queried"), anyString(), eq(course), any(), anyString());
    ordered.verify(queries).byProvider(any());
  }

  @Test
  void theAuditWriteHappensBeforeTheSqlDomainRead() throws Exception {
    report("/domains");
    var ordered = inOrder(audit, queries);
    ordered.verify(audit).record(eq("consumption.course.domains.queried"), anyString(), eq(course), any(), anyString());
    ordered.verify(queries).byDomain(any());
  }

  @Test
  void theAuditWriteHappensBeforeTheSqlSeriesRead() throws Exception {
    report("/timeseries");
    var ordered = inOrder(audit, queries);
    ordered.verify(audit).record(eq("consumption.course.timeseries.queried"), anyString(), eq(course), any(), anyString());
    ordered.verify(queries).timeseries(any(), any());
  }

  @Test
  void anAuditOutagePreventsEverySqlReadAndNeverReturnsAnEmptySuccess() throws Exception {
    add(attempt("2024-10-02T12:00:00Z").cost("123.45"));
    doThrow(new DataAccessResourceFailureException("private audit connection string"))
        .when(audit).record(startsWith("consumption.course."), anyString(), any(), any(), anyString());
    for (String suffix : new String[]{"", "/domains", "/timeseries"}) {
      var response = get(base() + suffix, teacherHeaders(), Map.of("from", FROM, "to", TO, "granularity", "day"));
      var problem = body(response, 503);
      assertThat(problem.path("error").asText()).isEqualTo("dependency_unavailable");
      assertThat(problem.path("retry_after").asInt()).isEqualTo(30);
      assertThat(response.getBody()).doesNotContain("123.4500", "private audit", "jdbc:", "stackTrace");
    }
    verify(queries, never()).byProvider(any());
    verify(queries, never()).byDomain(any());
    verify(queries, never()).timeseries(any(), any());
  }

  @ParameterizedTest
  @CsvSource({"summary,root", "domains,/domains", "timeseries,/timeseries"})
  void queryFailuresKeepTheAuditAndHideDatabaseDiagnostics(String operation, String suffix) throws Exception {
    var failure = new DataAccessResourceFailureException("jdbc:postgresql://private-host secret-password");
    doThrow(failure).when(queries).byProvider(any());
    doThrow(failure).when(queries).byDomain(any());
    doThrow(failure).when(queries).timeseries(any(), any());
    String pathSuffix = "root".equals(suffix) ? "" : suffix;
    var response = get(base() + pathSuffix, teacherHeaders(), Map.of("from", FROM, "to", TO, "granularity", "day"));
    var problem = body(response, 503);
    assertThat(problem.path("error").asText()).isEqualTo("dependency_unavailable");
    assertThat(response.getBody()).doesNotContain("jdbc:", "private-host", "secret-password", "stackTrace");
    assertThat(audits("consumption.course." + operation + ".queried")).isEqualTo(1);
  }

  @Test
  void validationAndAuthorizationFailuresDoNotCreateSuccessfulQueryAuditEvents() throws Exception {
    body(get(base(), identity(student, "STUDENT"), dates()), 403);
    body(get(base(), teacherHeaders(), Map.of("from", FROM, "to", TO, "provider", "bad/provider")), 422);
    assertThat(audits("consumption.course.summary.queried")).isZero();
    assertThat(jdbc.queryForObject("select count(*) from llm.audit_events where resource_id=?",
        Integer.class, course)).isZero();
  }

  @Test
  void repeatedReadsRemainIndependentAuditedQueriesRatherThanReplayingAStaleSnapshot() throws Exception {
    add(attempt("2024-10-02T12:00:00Z"));
    assertThat(report("").path("calls").asInt()).isEqualTo(1);
    add(attempt("2024-10-02T12:00:01Z"));
    requestId = java.util.UUID.randomUUID().toString();
    assertThat(report("").path("calls").asInt()).isEqualTo(2);
    assertThat(audits("consumption.course.summary.queried")).isEqualTo(2);
    assertThat(jdbc.queryForObject("select count(distinct request_id) from llm.audit_events"
        + " where resource_id=? and action='consumption.course.summary.queried'",
        Integer.class, course)).isEqualTo(2);
  }

  @Test
  void aReadCannotMutateThePhysicalLogOrTheExistingCourseBudget() throws Exception {
    add(attempt("2024-10-02T12:00:00Z").cost(null));
    Long before = jdbc.queryForObject("select count(*) from llm.ai_call_log where course_cohort_id=?", Long.class, course);
    for (String suffix : new String[]{"", "/domains", "/timeseries"}) {
      report(suffix);
    }
    assertThat(jdbc.queryForObject("select count(*) from llm.ai_call_log where course_cohort_id=?",
        Long.class, course)).isEqualTo(before);
    assertThat(jdbc.queryForObject("select count(*) from llm.ai_call_log where course_cohort_id=? and cost_usd is null",
        Integer.class, course)).isEqualTo(1);
    assertThat(jdbc.queryForObject("select count(*) from llm.course_ai_budget where course_cohort_id=?",
        Integer.class, course)).isZero();
  }
}
