package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort.Membership;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.test.annotation.DirtiesContext;

/** Compatibilidad del contrato M2M previo con las consultas humanas nuevas. */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class CourseConsumptionHttpServiceCompatibilityIT extends AbstractCourseReportingHttpIT {
  @Autowired
  CourseConsumptionHttpServiceCompatibilityIT(TestRestTemplate client) {
    super(client);
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "/domains", "/timeseries"})
  void trustedDelegatedServiceAndHumanTeacherSeeTheSameScopedFacts(String suffix) throws Exception {
    add(attempt("2024-10-02T12:00:00Z").scope("GLOBAL").cost("0.13"));
    add(attempt("2024-10-02T12:00:01Z").scope("USER").cost("0.17"));
    add(attempt("2024-10-02T12:00:00Z").inCourse(otherCourse).cost("99"));
    var params = Map.of("from", FROM, "to", TO, "granularity", "day");
    var human = body(get(base() + suffix, teacherHeaders(), params), 200);
    requestId = UUID.randomUUID().toString();
    var delegated = body(get(base() + suffix, delegatedHeaders(), params), 200);
    assertThat(delegated).isEqualTo(human);
    assertThat(delegated.toString()).doesNotContain("99.0000", otherCourse.toString());
  }

  @Test
  void serviceDelegationStillNeedsMembershipInTheRequestedCohort() throws Exception {
    grants.remove(course + ":" + teacher);
    for (String suffix : new String[]{"", "/domains", "/timeseries"}) {
      body(get(base() + suffix, delegatedHeaders(),
          Map.of("from", FROM, "to", TO, "granularity", "day")), 403);
    }
  }

  @Test
  void delegatedReadOnlyTeacherCanReadButCannotUseTheBudgetMutationPath() throws Exception {
    grant(course, teacher, new Membership("PROFESSOR", "ACTIVE", true, false));
    body(get(base(), delegatedHeaders(), dates()), 200);
    body(get(budget(), delegatedHeaders(), Map.of()), 200);
    var headers = delegatedHeaders();
    headers.set("Idempotency-Key", UUID.randomUUID().toString());
    var request = json.createObjectNode().put("allocated_usd", "1");
    body(write(budget() + "/students/" + student, HttpMethod.PUT, headers, request), 403);
    assertThat(jdbc.queryForObject("select count(*) from llm.student_ai_allocation where course_cohort_id=?",
        Integer.class, course)).isZero();
  }

  @Test
  void serviceAuditKeepsTheServiceAndDelegatedUserAsDifferentIdentities() throws Exception {
    body(get(base(), delegatedHeaders(), dates()), 200);
    var row = jdbc.queryForMap("select actor_service,actor_user_id,request_id,traceparent from llm.audit_events"
        + " where resource_id=? and action='consumption.course.summary.queried'", course);
    assertThat(row.get("actor_service")).isEqualTo("backoffice-service");
    assertThat(row.get("actor_user_id")).isEqualTo(teacher);
    assertThat(row.get("request_id")).isEqualTo(requestId);
    assertThat(row.get("traceparent")).isEqualTo(TRACE);
  }

  @Test
  void successfulHumanReadsDoNotRequireClientSuppliedServiceHeaders() throws Exception {
    var headers = teacherHeaders();
    assertThat(headers.containsKey("X-Service-Id")).isFalse();
    assertThat(headers.containsKey("X-Service-Scopes")).isFalse();
    body(get(base(), headers, dates()), 200);
    var actor = jdbc.queryForObject("select actor_user_id from llm.audit_events"
        + " where resource_id=? and action='consumption.course.summary.queried'", UUID.class, course);
    assertThat(actor).isEqualTo(teacher);
  }

  private HttpHeaders delegatedHeaders() {
    var headers = new HttpHeaders();
    headers.set("X-Principal-Type", "service");
    headers.set("X-Service-Id", "backoffice-service");
    headers.set("X-Service-Scopes", "llm.golden-set.manage");
    headers.set("X-Delegated-User", teacher.toString());
    headers.set("X-Actor-Id", teacher.toString());
    headers.set("X-User-Roles", "TEACHER");
    headers.set("X-Request-Id", requestId);
    headers.set("traceparent", TRACE);
    headers.setContentType(org.springframework.http.MediaType.APPLICATION_JSON);
    return headers;
  }
}
