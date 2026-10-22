package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort.Membership;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Matriz de identidad sobre HTTP real; no simula que el Gateway externo fue probado. */
class CourseConsumptionHttpSecurityIT extends AbstractCourseReportingHttpIT {
  @Autowired
  CourseConsumptionHttpSecurityIT(TestRestTemplate client) {
    super(client);
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "/domains", "/timeseries"})
  void anonymousRequestsCannotRevealWhetherACohortHasConsumption(String suffix) throws Exception {
    add(attempt("2024-10-02T12:00:00Z").cost("19.75000000"));
    var headers = new HttpHeaders();
    headers.set("X-Request-Id", requestId);
    var response = get(base() + suffix, headers, parameters());
    body(response, 401);
    assertThat(response.getBody()).doesNotContain("19.7500", student.toString(), "tokens_in");
    assertThat(audits(action(suffix))).isZero();
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "/domains", "/timeseries"})
  void aStudentCannotReadEvenIfTheMembershipServiceMistakenlySaysTeacher(String suffix) throws Exception {
    grant(course, student, EDITOR);
    add(attempt("2024-10-02T12:00:00Z"));
    body(get(base() + suffix, identity(student, "STUDENT"), parameters()), 403);
    verify(queries, never()).byProvider(any());
    verify(queries, never()).byDomain(any());
    verify(queries, never()).timeseries(any(), any());
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "/domains", "/timeseries"})
  void teacherRoleAndClientSuppliedCohortHeadersDoNotGrantMembership(String suffix) throws Exception {
    var stranger = UUID.randomUUID();
    var headers = identity(stranger, "PROFESSOR");
    headers.set("X-Teacher-Course-Ids", course.toString());
    headers.set("X-Actor-Id", teacher.toString());
    body(get(base() + suffix, headers, parameters()), 403);
    assertThat(audits(action(suffix))).isZero();
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "/domains", "/timeseries"})
  void membershipInAnotherCohortDoesNotAuthorizeThisOne(String suffix) throws Exception {
    grant(otherCourse, teacher, EDITOR);
    grants.remove(course + ":" + teacher);
    add(attempt("2024-10-02T12:00:00Z"));
    body(get(base() + suffix, teacherHeaders(), parameters()), 403);
    assertThat(audits(action(suffix))).isZero();
  }

  @ParameterizedTest
  @CsvSource({"PROFESSOR,true", "GESTOR,true", "TEACHER,true", "DOCENTE,true",
      "PROFESSOR_READ_ONLY,false"})
  void acceptedCourseRolesCanReadWithoutRequiringWritePermission(String membershipRole, boolean writable)
      throws Exception {
    grant(course, teacher, new Membership(membershipRole, "ACTIVE", true, writable));
    add(attempt("2024-10-02T12:00:00Z"));
    assertThat(report("").path("calls").asInt()).isEqualTo(1);
    assertThat(report("/domains").path("items")).hasSize(1);
    assertThat(report("/timeseries").path("points")).hasSize(3);
  }

  @ParameterizedTest
  @CsvSource({"PROFESSOR,INACTIVE,true", "PROFESSOR,PENDING,true", "PROFESSOR,ACTIVE,false",
      "STUDENT,ACTIVE,true", "OBSERVER,ACTIVE,true"})
  void anInactiveOrNonTeacherMembershipCannotRead(String role, String state, boolean active) throws Exception {
    grant(course, teacher, new Membership(role, state, active, true));
    for (String suffix : new String[]{"", "/domains", "/timeseries"}) {
      body(get(base() + suffix, teacherHeaders(), parameters()), 403);
      assertThat(audits(action(suffix))).isZero();
    }
    verify(queries, never()).byProvider(any());
    verify(queries, never()).byDomain(any());
    verify(queries, never()).timeseries(any(), any());
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "/domains", "/timeseries"})
  void coursesOutageIsUnavailableRatherThanAnEmptySuccessfulReport(String suffix) throws Exception {
    doThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "private-courses-diagnostic"))
        .when(memberships).membership(any(), any(), any());
    var response = get(base() + suffix, teacherHeaders(), parameters());
    var problem = body(response, 503);
    assertThat(problem.path("error").asText()).isEqualTo("dependency_unavailable");
    assertThat(response.getBody()).doesNotContain("private-courses-diagnostic", "providers", "points");
    assertThat(audits(action(suffix))).isZero();
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "/domains", "/timeseries"})
  void anAdminCanReadWithoutDependingOnTeacherMembership(String suffix) throws Exception {
    doThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Courses is down"))
        .when(memberships).membership(any(), any(), any());
    add(attempt("2024-10-02T12:00:00Z"));
    body(get(base() + suffix, identity(UUID.randomUUID(), "ADMIN"), parameters()), 200);
    verify(memberships, never()).membership(any(), any(), any());
    assertThat(audits(action(suffix))).isEqualTo(1);
  }

  @Test
  void aTeacherCannotUseGlobalAdminReportsAsAnAlternativeRoute() throws Exception {
    body(get("/api/llm/admin/consumption/summary", teacherHeaders(), dates()), 403);
    body(get("/api/llm/admin/consumption/providers", teacherHeaders(), dates()), 403);
    body(get("/api/llm/admin/consumption/domains", teacherHeaders(), dates()), 403);
  }

  @Test
  void aTeacherCanReadMultipleCohortsOnlyWhenEachHasItsOwnMembership() throws Exception {
    grant(otherCourse, teacher, EDITOR);
    add(attempt("2024-10-02T12:00:00Z").cost("0.12"));
    add(attempt("2024-10-02T12:00:00Z").inCourse(otherCourse).cost("0.34"));
    assertCost(report(""), "0.12");
    var other = body(get("/api/llm/courses/" + otherCourse + "/ai-consumption", teacherHeaders(), dates()), 200);
    assertCost(other, "0.34");
    assertThat(other.path("course_cohort_id").asText()).isEqualTo(otherCourse.toString());
  }

  private Map<String, String> parameters() {
    return Map.of("from", FROM, "to", TO, "granularity", "day");
  }

  private static String action(String suffix) {
    return "consumption.course." + switch (suffix) {
      case "/domains" -> "domains";
      case "/timeseries" -> "timeseries";
      default -> "summary";
    } + ".queried";
  }
}
