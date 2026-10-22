package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort.Membership;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.test.annotation.DirtiesContext;

/** Recorridos humanos completos de administración, reparto y lectura por red. */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class CourseBudgetHumanHttpJourneyIT extends AbstractCourseReportingHttpIT {
  @Autowired
  CourseBudgetHumanHttpJourneyIT(TestRestTemplate client) {
    super(client);
  }

  @Test
  void adminSetsThePoolTeacherDistributesAndReportsRemainInformative() throws Exception {
    setPool("10.0000");
    assign(student, "2.0000", teacherHeaders(), UUID.randomUUID(), 200);
    UUID second = UUID.randomUUID();
    grant(course, second, new Membership("STUDENT", "ACTIVE", true, false));
    var bulk = json.createObjectNode().put("allocated_usd", "3.0000").put("reason", "synthetic HTTP journey");
    bulk.putArray("student_ids").add(second.toString());
    body(write(budget() + "/students/bulk", HttpMethod.POST, idempotent(teacherHeaders(), UUID.randomUUID()), bulk), 200);
    var pool = body(get(budget(), teacherHeaders(), Map.of()), 200);
    assertThat(pool.path("total_usd").asText()).isEqualTo("10.0000");
    assertThat(pool.path("allocated_usd").asText()).isEqualTo("5.0000");
    assertThat(pool.path("available_usd").asText()).isEqualTo("5.0000");
    assertThat(pool.path("enforcement").asText()).isEqualTo("INFORMATIVE");
    var students = body(get(budget() + "/students", teacherHeaders(), Map.of()), 200);
    assertThat(students.toString()).contains(student.toString(), second.toString());
    assertThat(audits("consumption.course-budget.queried")).isEqualTo(1);
    assertThat(audits("consumption.allocations.queried")).isEqualTo(1);
    assertThat(report("").path("calls").asInt()).isZero();
  }

  @ParameterizedTest
  @ValueSource(strings = {"PROFESSOR", "GESTOR", "TEACHER", "DOCENTE"})
  void everySupportedWriterRoleCanUseHumanAssignments(String role) throws Exception {
    setPool("5");
    grant(course, teacher, new Membership(role, "ACTIVE", true, true));
    assign(student, "1.25", identity(teacher, role), UUID.randomUUID(), 200);
    assertThat(allocationCount()).isEqualTo(1);
    var pool = body(get(budget(), identity(teacher, role), Map.of()), 200);
    assertThat(pool.path("allocated_usd").asText()).isEqualTo("1.2500");
  }

  @Test
  void aReadOnlyTeacherCannotWriteEitherPathEvenWhenBothDestinationsAreValidStudents() throws Exception {
    setPool("10");
    grant(course, teacher, new Membership("PROFESSOR_READ_ONLY", "ACTIVE", true, false));
    body(get(budget(), teacherHeaders(), Map.of()), 200);
    body(get(budget() + "/students", teacherHeaders(), Map.of()), 200);
    assign(student, "1", teacherHeaders(), UUID.randomUUID(), 403);
    var bulk = json.createObjectNode().put("allocated_usd", "1");
    bulk.putArray("student_ids").add(student.toString());
    body(write(budget() + "/students/bulk", HttpMethod.POST, idempotent(teacherHeaders(), UUID.randomUUID()), bulk), 403);
    verify(memberships, never()).membership(eq(course), eq(student), any());
    assertThat(allocationCount()).isZero();
  }

  @Test
  void grantingWriteAfterARejectedRequestAllowsTheSameIdempotencyKey() throws Exception {
    setPool("5");
    UUID key = UUID.randomUUID();
    grant(course, teacher, new Membership("PROFESSOR", "ACTIVE", true, false));
    assign(student, "1.25", teacherHeaders(), key, 403);
    grant(course, teacher, EDITOR);
    assign(student, "1.25", teacherHeaders(), key, 200);
    assertThat(allocationCount()).isEqualTo(1);
  }

  @Test
  void humanReplayPreservesTheOriginalAssignmentAndAChangedBodyConflicts() throws Exception {
    setPool("5");
    UUID key = UUID.randomUUID();
    JsonNode first = assign(student, "1.25", teacherHeaders(), key, 200);
    JsonNode replay = assign(student, "1.25", teacherHeaders(), key, 200);
    assertThat(replay).isEqualTo(first);
    var conflict = assign(student, "2.50", teacherHeaders(), key, 409);
    assertThat(conflict.path("error").asText()).isEqualTo("idempotency_conflict");
    assertThat(allocationCount()).isEqualTo(1);
  }

  @Test
  void aHumanAdminCanAllocateWithoutPretendingToBelongToTheCohort() throws Exception {
    setPool("5");
    UUID admin = UUID.randomUUID();
    assign(student, "1", identity(admin, "ADMIN"), UUID.randomUUID(), 200);
    verify(memberships, never()).membership(eq(course), eq(admin), any());
    verify(memberships).membership(eq(course), eq(student), any());
    assertThat(allocationCount()).isEqualTo(1);
  }

  @Test
  void aValidTeacherCannotUseBulkToAllocateToAnInactiveOrForeignStudent() throws Exception {
    setPool("10");
    UUID foreign = UUID.randomUUID();
    var bulk = json.createObjectNode().put("allocated_usd", "1");
    bulk.putArray("student_ids").add(student.toString()).add(foreign.toString());
    body(write(budget() + "/students/bulk", HttpMethod.POST, idempotent(teacherHeaders(), UUID.randomUUID()), bulk), 403);
    assertThat(allocationCount()).isZero();
    var pool = body(get(budget(), teacherHeaders(), Map.of()), 200);
    assertThat(pool.path("allocated_usd").asText()).isEqualTo("0.0000");
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "/students"})
  void mandatoryReadAuditFailurePreventsBudgetDisclosure(String suffix) throws Exception {
    setPool("7.8912");
    doThrow(new DataAccessResourceFailureException("private budget audit connection"))
        .when(audit).record(anyString(), anyString(), eq(course), any(), anyString());
    var response = get(budget() + suffix, teacherHeaders(), Map.of());
    var problem = body(response, 503);
    assertThat(problem.path("error").asText()).isEqualTo("dependency_unavailable");
    assertThat(response.getBody()).doesNotContain("7.8912", "private budget audit");
  }

  @Test
  void studentAndForeignTeacherCannotReadOrWriteTheHumanBudgetRoutes() throws Exception {
    setPool("5");
    for (HttpHeaders headers : new HttpHeaders[]{identity(student, "STUDENT"), identity(UUID.randomUUID(), "PROFESSOR")}) {
      body(get(budget(), headers, Map.of()), 403);
      body(get(budget() + "/students", headers, Map.of()), 403);
      assign(student, "1", headers, UUID.randomUUID(), 403);
    }
    assertThat(allocationCount()).isZero();
  }

  @Test
  void allocationInOneCohortDoesNotAppearInAnotherAuthorizedCohort() throws Exception {
    setPool("5");
    assign(student, "1", teacherHeaders(), UUID.randomUUID(), 200);
    grant(otherCourse, teacher, EDITOR);
    var untouched = body(get("/api/llm/courses/" + otherCourse + "/ai-budget", teacherHeaders(), Map.of()), 200);
    assertThat(untouched.path("total_usd").asText()).isEqualTo("0.0000");
    assertThat(untouched.path("allocated_usd").asText()).isEqualTo("0.0000");
    assertThat(untouched.path("version").asInt()).isZero();
  }

  private void setPool(String amount) throws Exception {
    var value = json.createObjectNode().put("total_usd", amount).put("reason", "synthetic HTTP scenario");
    body(write("/api/llm/admin/courses/" + course + "/ai-budget", HttpMethod.PUT,
        identity(UUID.randomUUID(), "ADMIN"), value), 200);
  }

  private JsonNode assign(UUID target, String amount, HttpHeaders headers, UUID key, int status) throws Exception {
    var value = json.createObjectNode().put("allocated_usd", amount).put("reason", "synthetic HTTP assignment");
    return body(write(budget() + "/students/" + target, HttpMethod.PUT, idempotent(headers, key), value), status);
  }

  private static HttpHeaders idempotent(HttpHeaders headers, UUID key) {
    headers.set("Idempotency-Key", key.toString());
    return headers;
  }

  private long allocationCount() {
    return jdbc.queryForObject("select count(*) from llm.student_ai_allocation where course_cohort_id=?", Long.class, course);
  }
}
