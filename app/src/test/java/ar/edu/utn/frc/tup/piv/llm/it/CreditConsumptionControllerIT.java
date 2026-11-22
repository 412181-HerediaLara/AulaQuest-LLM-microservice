package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.times;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AuditRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseRosterPort;
import ar.edu.utn.frc.tup.piv.llm.support.GatewayHeaders;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.server.ResponseStatusException;

/** HTTP completo con PostgreSQL/Flyway y autoridad Courses simulada, no E2E desplegada. */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class CreditConsumptionControllerIT extends AbstractIntegrationIT {
  private static final String OWN = "/api/llm/me/ai-consumption";
  private static final String ADMIN = "/api/llm/admin/consumption";
  private UUID course;
  private UUID student;
  @MockitoBean
  private CourseMembershipPort memberships;
  @MockitoBean
  private CourseRosterPort roster;
  @MockitoSpyBean
  private AuditRepository audit;

  @BeforeEach
  void creditFixture() {
    course = UUID.randomUUID();
    ownCourse(course);
    student = UUID.randomUUID();
    when(memberships.membership(any(), any(), any())).thenAnswer(call ->
        new CourseMembershipPort.Membership(course.equals(call.getArgument(0)) && student.equals(call.getArgument(1))
            ? "STUDENT" : "OUTSIDER", "ACTIVE"));
    jdbc.update("insert into llm.course_ai_budget(course_cohort_id,version,total_usd,created_by) values (?,1,10,?)", course, TEACHER);
    allocation("0.5");
  }

  @Test
  void humanStudentAndAdminShareCreditsButNeverShareMonetaryOrAdministrativeDto() throws Exception {
    var mine = response(human(get(OWN).param("course_cohort_id", course.toString()), student, "STUDENT"));
    assertThat(mine.path("balance").path("allocated").path("credits").asText()).isEqualTo("50000");
    // Modo LEDGER por defecto: el desglose por categoría solo existe con el saldo cosmético.
    assertThat(mine.path("usage_by_category").isArray()).isTrue();
    assertThat(mine.path("usage_by_category").size()).isZero();
    assertThat(mine.toString()).doesNotContain("usd", "student_id", "actor_id", "request_id", "source_unit");
    var administrative = response(asHumanAdmin(get(ADMIN + "/credits").param("course_cohort_id", course.toString())
        .param("student_id", student.toString())));
    assertThat(administrative.path("balance").path("allocated").path("usd").asText()).isEqualTo("0.50000000");
    assertThat(administrative.path("balance").path("allocated").path("exact_credits"))
        .isEqualTo(mine.path("balance").path("allocated").path("exact_credits"));
    assertThat(administrative.path("policy")).isEqualTo(mine.path("policy"));
    response(human(get(OWN).param("course_cohort_id", course.toString()), student, "STUDENT"));
    assertThat(jdbc.queryForObject("select count(*) from llm.gateway_economic_accounts where course_cohort_id=?",
        Integer.class, course)).isZero();
    assertThat(jdbc.queryForObject("select count(*) from llm.student_ai_allocation where course_cohort_id=?",
        Integer.class, course)).isEqualTo(1);
  }

  @Test
  void ownReadRejectsIdentityManipulationForeignCohortsAndAdministrativeViews() throws Exception {
    assertThat(call(get(OWN).param("course_cohort_id", course.toString())).getStatus()).isIn(401, 403);
    assertThat(call(human(get(OWN).param("course_cohort_id", course.toString()), UUID.randomUUID(), "STUDENT")).getStatus())
        .isEqualTo(403);
    assertThat(call(human(get(OWN).param("course_cohort_id", UUID.randomUUID().toString()), student, "STUDENT")).getStatus())
        .isEqualTo(403);
    assertThat(call(human(get(OWN).param("course_cohort_id", course.toString()).param("student_id", TEACHER.toString()),
        student, "STUDENT")).getStatus()).isEqualTo(422);
    assertThat(call(human(get(OWN + "/history").param("course_cohort_id", course.toString()).param("view", "EVENTS"),
        student, "STUDENT")).getStatus()).isEqualTo(422);
    for (String path : new String[] {"/credits", "/credits/history", "/credit-policy", "/calls"}) {
      assertThat(call(human(get(ADMIN + path).param("course_cohort_id", course.toString()).param("student_id", student.toString()),
          student, "STUDENT")).getStatus()).isEqualTo(403);
      assertThat(call(human(get(ADMIN + path), TEACHER, "PROFESSOR")).getStatus()).isEqualTo(403);
    }
  }

  @Test
  void trustedM2mDelegationWorksButWrongServiceScopeOrMissingSubjectNeverReadsOtherData() throws Exception {
    var valid = get(OWN).param("course_cohort_id", course.toString()).header("X-Principal-Type", "service")
        .header("X-Service-Id", "practice-service").header("X-Service-Scopes", "llm.tutor.interact")
        .header("X-Delegated-User", student.toString());
    assertThat(call(valid).getStatus()).isEqualTo(200);
    assertThat(call(get(OWN).param("course_cohort_id", course.toString()).header("X-Principal-Type", "service")
        .header("X-Service-Id", "other-service").header("X-Service-Scopes", "llm.tutor.interact")
        .header("X-Delegated-User", student.toString())).getStatus()).isIn(401, 403);
    assertThat(call(get(OWN).param("course_cohort_id", course.toString()).header("X-Principal-Type", "service")
        .header("X-Service-Id", "practice-service").header("X-Service-Scopes", "wrong.scope")
        .header("X-Delegated-User", student.toString())).getStatus()).isIn(401, 403);
    assertThat(call(get(OWN).param("course_cohort_id", course.toString()).header("X-Principal-Type", "service")
        .header("X-Service-Id", "practice-service").header("X-Service-Scopes", "llm.tutor.interact")).getStatus()).isIn(401, 403);
  }

  @Test
  void unknownUsageAndUnlinkedLegacyCostAreNotInventedAsFreeOrReported() throws Exception {
    physical("tutor", student, 100, 50);
    physical("tutor", student, null, null);
    physical("moderation", student, 999, 999);
    physical("tutor", UUID.randomUUID(), 999, 999);
    var mine = response(human(get(OWN).param("course_cohort_id", course.toString()), student, "STUDENT"));
    var usage = mine.path("physical_usage");
    assertThat(usage.path("recorded_attempts").asLong()).isEqualTo(2);
    assertThat(usage.path("tokens_total").isNull()).isTrue();
    assertThat(usage.path("known_tokens_total").asLong()).isEqualTo(150);
    assertThat(usage.path("unknown_attempts").asLong()).isEqualTo(1);
    assertThat(usage.path("has_legacy_usage").asBoolean()).isTrue();
    var calls = response(asHumanAdmin(get(ADMIN + "/calls").param("course_cohort_id", course.toString())
        .param("attributed_user_id", student.toString()).param("domain", "tutor")));
    assertThat(calls.path("items").size()).isEqualTo(2);
    assertThat(calls.path("items").get(0).path("physical_cost").path("usd").isNull()).isTrue();
    assertThat(calls.path("items").get(0).path("applied_price").isNull()).isTrue();
    assertThat(calls.path("items").get(0).path("financial_link").path("status").asText()).isEqualTo("UNLINKED");
  }

  @Test
  void paginationIsAccountBoundAndHistoricalAllocationDeltaIsNotTheAbsoluteTotal() throws Exception {
    allocation("0.6");
    allocation("0.7");
    var first = response(human(get(OWN + "/history").param("course_cohort_id", course.toString()).param("limit", "1"),
        student, "STUDENT"));
    assertThat(first.path("items").get(0).path("posted_delta").path("credits").asText()).isEqualTo("10000");
    String cursor = first.path("next_cursor").asText();
    var next = response(human(get(OWN + "/history").param("course_cohort_id", course.toString())
        .param("limit", "1").param("cursor", cursor), student, "STUDENT"));
    assertThat(next.path("items").get(0).path("id")).isNotEqualTo(first.path("items").get(0).path("id"));
    assertThat(call(human(get(OWN + "/history").param("course_cohort_id", course.toString())
        .param("view", "RESERVATIONS").param("cursor", cursor), student, "STUDENT")).getStatus()).isEqualTo(422);
    assertThat(call(human(get(OWN + "/history").param("course_cohort_id", course.toString()).param("limit", "101"),
        student, "STUDENT")).getStatus()).isEqualTo(422);
  }

  @Test
  void coursesAndAuditFailurePreventDisclosureAndErrorsUseCommonProblemContract() throws Exception {
    when(memberships.membership(any(), any(), any())).thenThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE));
    var unavailable = call(human(get(OWN).param("course_cohort_id", course.toString()), student, "STUDENT"));
    assertThat(unavailable.getStatus()).isEqualTo(503);
    assertThat(json.readTree(unavailable.getContentAsString()).has("code")).isTrue();
    doThrow(new DataAccessResourceFailureException("synthetic audit failure"))
        .when(audit).record(anyString(), anyString(), any(), any(), anyString());
    var blocked = call(asHumanAdmin(get(ADMIN + "/credits").param("course_cohort_id", course.toString())
        .param("student_id", student.toString())));
    assertThat(blocked.getStatus()).isEqualTo(503);
    assertThat(blocked.getContentAsString()).doesNotContain("50000", "allocated", "synthetic audit failure");
  }

  @Test
  void policyValidationAndLegacyFinancialContractStayCompatible() throws Exception {
    var policy = response(asHumanAdmin(get(ADMIN + "/credit-policy")));
    assertThat(policy.path("version").asText()).isEqualTo("CREDITS_V1");
    assertThat(policy.path("factor").asText()).isEqualTo("100000");
    assertThat(policy.path("source_unit").asText()).isEqualTo("USD");
    verify(audit).record(eq("AI_CREDIT_POLICY_VIEWED"), eq("ai-credit-policy"), any(), any(),
        eq("{\"policy_version\":\"CREDITS_V1\"}"));
    assertThat(jdbc.queryForObject("select count(*) from llm.audit_events where action='AI_CREDIT_POLICY_VIEWED'"
        + " and resource_type='ai-credit-policy' and actor_user_id=?", Integer.class, TEACHER)).isPositive();
    var old = response(human(get("/api/llm/me/ai-economic-balance").param("course_cohort_id", course.toString()),
        student, "STUDENT"));
    assertThat(old.path("allocated_usd").asText()).isEqualTo("0.50000000");
    assertThat(call(human(get(OWN).param("course_cohort_id", course.toString()).param("from", "2020-01-01")
        .param("to", "2026-01-01"), student, "STUDENT")).getStatus()).isEqualTo(422);
    var empty = response(asHumanAdmin(get(ADMIN + "/calls").param("course_cohort_id", course.toString())
        .param("model", "' OR 1=1 --")));
    assertThat(empty.path("items").size()).isZero();
  }

  @Test
  void policyAuditFailureReturnsServiceUnavailableWithoutExposingPolicy() throws Exception {
    doThrow(new DataAccessResourceFailureException("synthetic policy audit failure"))
        .when(audit).record(eq("AI_CREDIT_POLICY_VIEWED"), anyString(), any(), any(), anyString());
    var blocked = call(asHumanAdmin(get(ADMIN + "/credit-policy")));
    assertThat(blocked.getStatus()).isEqualTo(503);
    assertThat(json.readTree(blocked.getContentAsString()).has("code")).isTrue();
    assertThat(blocked.getContentAsString()).doesNotContain("CREDITS_V1", "100000", "rounding",
        "synthetic policy audit failure");
  }

  private void allocation(String value) {
    jdbc.update("insert into llm.student_ai_allocation"
        + "(course_cohort_id,student_id,allocated_usd,source,idempotency_key,created_by,created_at)"
        + " values (?,?,?,'ADMIN_POOL',?,?,clock_timestamp())", course, student,
        new BigDecimal(value), UUID.randomUUID(), TEACHER);
  }

  @Test
  void administrativeM2mUsesExistingScopeAndEveryPersonalReadIsAudited() throws Exception {
    for (String path : new String[] {"/credits", "/credits/history", "/calls", "/credit-policy"}) {
      var request = get(ADMIN + path).param("course_cohort_id", course.toString());
      if (path.startsWith("/credits")) {
        request.param("student_id", student.toString());
      }
      response(request.header("X-Principal-Type", "service").header("X-Service-Id", "backoffice-service")
          .header("X-Service-Scopes", "llm.golden-set.manage").header("X-Delegated-User", TEACHER.toString())
          .header("X-Actor-Id", TEACHER.toString()).header("X-User-Roles", "ADMIN"));
    }
    verify(audit, times(4)).record(anyString(), anyString(), any(), any(), anyString());
  }

  private void physical(String domain, UUID attributed, Integer input, Integer output) {
    physicalCost(domain, attributed, input, output, null);
  }

  @Test
  void readOnlyProfessorSeesAllCourseDomainsAndUnallocatedStudentsWithoutSeeingAdministrativeData() throws Exception {
    UUID withoutBudget = UUID.randomUUID();
    teacherMemberships(withoutBudget);
    physicalCost("tutor", student, 10, 5, new BigDecimal("0.01"));
    physicalCost("moderation", student, 100, 50, new BigDecimal("0.2"));
    physical("practical_grader", withoutBudget, 30, null);
    String route = "/api/llm/courses/" + course + "/ai-consumption/credits";
    var report = response(human(get(route), TEACHER, "PROFESSOR"));
    assertThat(report.path("financial").path("balance").path("allocated").path("credits").asText()).isEqualTo("50000");
    assertThat(report.path("financial").path("balance").path("consumed").path("credits").asText()).isEqualTo("0");
    assertThat(report.path("physical").path("totals").path("usage").path("recorded_attempts").asLong()).isEqualTo(3);
    assertThat(report.path("physical").path("totals").path("costs").path("cost_usd").isNull()).isTrue();
    assertThat(report.path("physical").path("domains").toString()).contains("moderation", "practical_grader", "tutor");
    var detail = response(human(get(route + "/students/" + student), TEACHER, "PROFESSOR"));
    var mine = response(human(get(OWN).param("course_cohort_id", course.toString()), student, "STUDENT"));
    assertThat(detail.path("balance").path("available").path("exact_credits"))
        .isEqualTo(mine.path("balance").path("available").path("exact_credits"));
    assertThat(detail.path("physical").path("totals").path("costs").path("known_cost_usd").asText()).isEqualTo("0.21000000");
    var rows = response(human(get(route + "/students"), TEACHER, "PROFESSOR"));
    assertThat(rows.path("items").size()).isEqualTo(2);
    assertThat(rows.path("items").toString()).contains(withoutBudget.toString());
    assertThat(call(human(put("/api/llm/courses/" + course + "/ai-budget/students/" + student)
        .header("Idempotency-Key", UUID.randomUUID()).contentType(MediaType.APPLICATION_JSON)
        .content("{\"allocated_usd\":\"0.6000\"}"), TEACHER, "PROFESSOR")).getStatus()).isEqualTo(403);
    assertThat(response(asHumanAdmin(get(route))).path("financial").path("balance").path("allocated"))
        .isEqualTo(report.path("financial").path("balance").path("allocated"));
    assertThat(detail.toString()).doesNotContain("actor_id", "traceparent", "origin", "request_id");
  }

  @Test
  void rosterPagesIncludeStudentsWithoutRecordsAndApplySearchAndCostBeforeLimiting() throws Exception {
    UUID classmate = UUID.randomUUID();
    UUID withoutRecords = UUID.randomUUID();
    teacherMemberships(classmate);
    when(roster.students(eq(course), any())).thenReturn(Map.of(
        student, new CourseRosterPort.Student("Álvaro", true),
        classmate, new CourseRosterPort.Student("Zoe", true),
        withoutRecords, new CourseRosterPort.Student("Bruno", true)));
    allocation("0.6");
    physicalCost("tutor", student, 10, 5, new BigDecimal("0.03"));
    physicalCost("tutor", classmate, 10, 5, new BigDecimal("0.20"));
    String route = "/api/llm/courses/" + course + "/ai-consumption/credits/roster";

    var first = response(human(get(route).param("size", "1").param("sort", "cost,desc"), TEACHER, "PROFESSOR"));
    assertThat(first.path("page").path("total_items").asInt()).isEqualTo(3);
    assertThat(first.path("items").get(0).path("student_id").asText()).isEqualTo(classmate.toString());
    assertThat(first.path("items").get(0).path("record").isObject()).isTrue();
    assertThat(first.toString()).doesNotContain("Zoe", "Álvaro", "Bruno");

    var last = response(human(get(route).param("page", "2").param("size", "1").param("sort", "allocated,desc"),
        TEACHER, "PROFESSOR"));
    assertThat(last.path("items").get(0).path("student_id").asText()).isEqualTo(withoutRecords.toString());
    assertThat(last.path("items").get(0).hasNonNull("record")).isFalse();

    var matching = response(human(get(route).param("q", "alvaro"), TEACHER, "PROFESSOR"));
    assertThat(matching.path("page").path("total_items").asInt()).isEqualTo(1);
    assertThat(matching.path("items").get(0).path("student_id").asText()).isEqualTo(student.toString());
    assertThat(matching.path("items").get(0).path("record").path("balance").path("allocated").path("credits").asText())
        .isEqualTo("60000");
    verify(memberships, never()).membership(eq(course), eq(student), any());
    verify(memberships, never()).membership(eq(course), eq(classmate), any());
    assertThat(call(human(get(route).param("size", "101"), TEACHER, "PROFESSOR")).getStatus()).isEqualTo(422);

    when(roster.students(eq(course), any())).thenThrow(
        ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes.unavailable("Courses", "courses", null));
    assertThat(call(human(get(route), TEACHER, "PROFESSOR")).getStatus()).isEqualTo(503);
  }

  @Test
  void professorHistoryAndRowsAreScopedAndCannotBeOpenedByStudentsOrForeignTeachers() throws Exception {
    teacherMemberships(UUID.randomUUID());
    allocation("0.6");
    String route = "/api/llm/courses/" + course + "/ai-consumption/credits";
    var first = response(human(get(route + "/history").param("student_id", student.toString()).param("limit", "1"),
        TEACHER, "PROFESSOR"));
    assertThat(first.path("items").get(0).path("domain").isNull()).isTrue();
    assertThat(first.path("items").get(0).path("posted_delta").path("credits").asText()).isEqualTo("10000");
    var next = response(human(get(route + "/history").param("student_id", student.toString()).param("limit", "1")
        .param("cursor", first.path("next_cursor").asText()), TEACHER, "PROFESSOR"));
    assertThat(next.path("items").get(0).path("id")).isNotEqualTo(first.path("items").get(0).path("id"));
    assertThat(response(human(get(route + "/history").param("view", "RESERVATIONS"), TEACHER, "PROFESSOR"))
        .path("items").size()).isZero();
    assertThat(call(human(get(route + "/history").param("view", "EVENTS"), TEACHER, "PROFESSOR")).getStatus()).isEqualTo(422);
    for (String suffix : new String[] {"", "/students", "/students/" + student, "/roster", "/history"}) {
      assertThat(call(human(get(route + suffix), student, "STUDENT")).getStatus()).isEqualTo(403);
      assertThat(call(human(get(route + suffix), UUID.randomUUID(), "PROFESSOR")).getStatus()).isEqualTo(403);
    }
    assertThat(call(human(get(route + "/students/" + UUID.randomUUID()), TEACHER, "PROFESSOR")).getStatus()).isEqualTo(403);
    String foreign = "/api/llm/courses/" + UUID.randomUUID() + "/ai-consumption/credits";
    assertThat(call(human(get(foreign), TEACHER, "PROFESSOR")).getStatus()).isEqualTo(403);
    doThrow(new DataAccessResourceFailureException("synthetic audit failure"))
        .when(audit).record(anyString(), anyString(), any(), any(), anyString());
    var unavailable = call(human(get(route), TEACHER, "PROFESSOR"));
    assertThat(unavailable.getStatus()).isEqualTo(503);
    assertThat(unavailable.getContentAsString()).doesNotContain("allocated", "physical", "synthetic audit failure");
  }

  private void teacherMemberships(UUID otherStudent) {
    when(memberships.membership(any(), any(), any())).thenAnswer(call -> {
      UUID cohort = call.getArgument(0);
      UUID user = call.getArgument(1);
      if (!course.equals(cohort)) {
        return new CourseMembershipPort.Membership(null, "ACTIVE", false, false);
      }
      if (TEACHER.equals(user)) {
        return new CourseMembershipPort.Membership("PROFESSOR_READ_ONLY", "ACTIVE", true, false);
      }
      return new CourseMembershipPort.Membership(student.equals(user) || otherStudent.equals(user) ? "STUDENT" : null,
          "ACTIVE", true, false);
    });
  }

  @Test
  void professorStudentPagesVerifyCandidatesAndUnavailableCoursesNeverGrantsAccess() throws Exception {
    UUID confirmed = UUID.randomUUID();
    teacherMemberships(confirmed);
    physical("moderation", confirmed, 2, 1);
    physical("platform", UUID.randomUUID(), 3, 1);
    String route = "/api/llm/courses/" + course + "/ai-consumption/credits";
    var seen = new java.util.HashSet<String>();
    int excluded = 0;
    String cursor = null;
    do {
      var request = get(route + "/students").param("limit", "1");
      if (cursor != null) {
        request.param("cursor", cursor);
      }
      var page = response(human(request, TEACHER, "PROFESSOR"));
      for (JsonNode row : page.path("items")) {
        assertThat(seen.add(row.path("student_id").asText())).isTrue();
      }
      excluded += page.path("unconfirmed_candidates").asInt();
      cursor = page.path("next_cursor").isNull() ? null : page.path("next_cursor").asText();
    } while (cursor != null);
    assertThat(seen).containsExactlyInAnyOrder(student.toString(), confirmed.toString());
    assertThat(excluded).isEqualTo(1);
    when(memberships.membership(any(), any(), any())).thenThrow(
        new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE));
    var denied = call(human(get(route), TEACHER, "PROFESSOR"));
    assertThat(denied.getStatus()).isEqualTo(503);
    assertThat(denied.getContentAsString()).doesNotContain("allocated", "synthetic unavailable");
  }

  @Test
  void platformSummaryAddsEveryCourseAndActivityWithoutCourseUsingTheCourseRules() throws Exception {
    String route = ADMIN + "/credits/platform";
    var before = response(asHumanAdmin(get(route)));
    UUID otherCourse = UUID.randomUUID();
    ownCourse(otherCourse);
    jdbc.update("insert into llm.student_ai_allocation"
        + "(course_cohort_id,student_id,allocated_usd,source,idempotency_key,created_by,created_at)"
        + " values (?,?,0.25,'ADMIN_POOL',?,?,clock_timestamp())", otherCourse, UUID.randomUUID(), UUID.randomUUID(), TEACHER);
    physicalCost("tutor", student, 10, 5, new BigDecimal("0.01"));
    jdbc.update("insert into llm.ai_call_log(occurred_at,function_key,provider,model,domain,input_tokens,output_tokens,"
        + "cost_usd,latency_ms,outcome,attempts,organization_id) values (clock_timestamp(),'SOCIAL_MODERATION','fake','fixture','moderation',"
        + "20,0,0.02,1,'OK',1,?)", TestOrganization.ID);
    var after = response(asHumanAdmin(get(route)));
    var single = response(asHumanAdmin(get("/api/llm/courses/" + course + "/ai-consumption/credits")));

    assertThat(after.has("course_cohort_id")).isTrue();
    assertThat(after.path("course_cohort_id").isNull()).isTrue();
    assertThat(after.path("policy")).isEqualTo(single.path("policy"));
    assertThat(delta(before, after, "financial", "balance", "allocated", "exact_credits")).isEqualByComparingTo("25000");
    assertThat(after.path("financial").path("student_accounts").asLong()
        - before.path("financial").path("student_accounts").asLong()).isEqualTo(1);
    assertThat(after.path("physical").path("totals").path("usage").path("recorded_attempts").asLong()
        - before.path("physical").path("totals").path("usage").path("recorded_attempts").asLong()).isEqualTo(2);
    assertThat(delta(before, after, "physical", "totals", "costs", "known_cost_usd")).isEqualByComparingTo("0.03");
    assertThat(after.path("physical_without_cohort").path("usage").path("recorded_attempts").asLong()
        - before.path("physical_without_cohort").path("usage").path("recorded_attempts").asLong()).isEqualTo(1);
    assertThat(delta(before, after, "physical_without_cohort", "costs", "known_cost_usd"))
        .isEqualByComparingTo("0.02");
    assertThat(single.has("physical_without_cohort")).isFalse();
    assertThat(after.path("physical").path("domains").toString()).contains("moderation", "tutor");
    verify(audit, times(2)).record(eq("PLATFORM_AI_CREDITS_VIEWED"), eq("platform-ai-budget"), any(), any(), eq(com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode()
        .put("from", java.time.LocalDate.now(java.time.ZoneOffset.UTC).withDayOfMonth(1).toString())
        .put("to", java.time.LocalDate.now(java.time.ZoneOffset.UTC).toString()).put("granularity", "day").toString()));
  }

  @Test
  void platformSummaryExcludesOtherOrganizationsIncludingActivityWithoutCohort() throws Exception {
    String route = ADMIN + "/credits/platform";
    UUID foreignOrganization = UUID.randomUUID();
    UUID foreignCourse = UUID.randomUUID();
    jdbc.update("insert into llm.course_organizations(course_id,organization_id) values (?,?)", foreignCourse, foreignOrganization);
    physicalCost("tutor", student, 10, 5, new BigDecimal("0.01"));
    platformActivity(TestOrganization.ID, course, "0.02");
    platformActivity(TestOrganization.ID, null, "0.03");
    var before = response(asHumanAdmin(get(route)));
    jdbc.update("insert into llm.student_ai_allocation"
        + "(course_cohort_id,student_id,allocated_usd,source,idempotency_key,created_by,created_at)"
        + " values (?,?,4,'ADMIN_POOL',?,?,clock_timestamp())", foreignCourse, UUID.randomUUID(), UUID.randomUUID(), TEACHER);
    platformActivity(foreignOrganization, foreignCourse, "2.00");
    platformActivity(foreignOrganization, null, "3.00");
    platformActivity(null, null, "4.00");
    var after = response(asHumanAdmin(get(route)));
    assertThat(after.path("financial")).isEqualTo(before.path("financial"));
    assertThat(after.path("physical")).isEqualTo(before.path("physical"));
    assertThat(after.path("financial").path("student_accounts").asLong()).isPositive();
    assertThat(after.path("physical").path("totals").path("usage").path("recorded_attempts").asLong()).isGreaterThanOrEqualTo(3);
    assertThat(new BigDecimal(after.path("physical").path("totals").path("costs").path("known_cost_usd").asText()))
        .isGreaterThanOrEqualTo(new BigDecimal("0.06"));
  }

  private void platformActivity(UUID organization, UUID cohort, String cost) {
    jdbc.update("insert into llm.ai_call_log(occurred_at,function_key,provider,model,domain,course_cohort_id,organization_id,"
        + "input_tokens,output_tokens,cost_usd,latency_ms,outcome,attempts)"
        + " values (clock_timestamp(),'SOCIAL_MODERATION','fake','fixture','moderation',?,?,20,0,?,1,'OK',1)",
        cohort, organization, new BigDecimal(cost));
  }

  @Test
  void platformSummaryIsAdminOnlyValidatesItsParametersAndFailsClosedWithoutAudit() throws Exception {
    String route = ADMIN + "/credits/platform";
    assertThat(call(human(get(route), TEACHER, "PROFESSOR")).getStatus()).isEqualTo(403);
    assertThat(call(human(get(route), student, "STUDENT")).getStatus()).isEqualTo(403);
    var foreign = call(asHumanAdmin(get(route).param("course_cohort_id", course.toString())));
    assertThat(foreign.getStatus()).isEqualTo(422);
    assertThat(json.readTree(foreign.getContentAsString()).has("code")).isTrue();
    assertThat(call(asHumanAdmin(get(route).param("from", "2020-01-01").param("to", "2026-01-01"))).getStatus())
        .isEqualTo(422);
    doThrow(new DataAccessResourceFailureException("synthetic platform audit failure"))
        .when(audit).record(eq("PLATFORM_AI_CREDITS_VIEWED"), anyString(), any(), any(), anyString());
    var blocked = call(asHumanAdmin(get(route)));
    assertThat(blocked.getStatus()).isEqualTo(503);
    assertThat(blocked.getContentAsString()).doesNotContain("allocated", "synthetic platform audit failure");
  }

  private static BigDecimal delta(JsonNode before, JsonNode after, String... path) {
    JsonNode from = before;
    JsonNode to = after;
    for (String field : path) {
      from = from.path(field);
      to = to.path(field);
    }
    return new BigDecimal(to.asText()).subtract(new BigDecimal(from.asText()));
  }

  private void physicalCost(String domain, UUID attributed, Integer input, Integer output, BigDecimal cost) {
    jdbc.update("insert into llm.ai_call_log(occurred_at,function_key,provider,model,domain,course_cohort_id,user_id,"
        + "input_tokens,output_tokens,cost_usd,latency_ms,outcome,attempts)"
        + " values (clock_timestamp(),'TUTOR','fake','fixture',?,?,?,?,?,?,1,'OK',1)",
        domain, course, attributed, input, output, cost);
  }

  private static MockHttpServletRequestBuilder human(MockHttpServletRequestBuilder request, UUID actor, String role) {
    return GatewayHeaders.humanAs(actor, role).apply(request);
  }

  private MockHttpServletResponse call(MockHttpServletRequestBuilder request) throws Exception {
    return mvc.perform(request).andReturn().getResponse();
  }

  private JsonNode response(MockHttpServletRequestBuilder request) throws Exception {
    var result = call(request);
    assertThat(result.getStatus()).as(result.getContentAsString()).isEqualTo(200);
    return json.readTree(result.getContentAsString());
  }
}
