package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.doReturn;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.AuditRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort.Membership;
import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Identidad humana y agregados SQL reales. No acredita sanitización del Gateway desplegado. */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class CourseConsumptionIT extends AbstractIntegrationIT {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID OTHER = UUID.randomUUID();
  private static final UUID STRANGER = UUID.randomUUID();
  private static final String BASE = "/api/llm/courses/" + COURSE + "/ai-consumption";
  private static final String FROM = "2026-10-01";
  private static final String TO = "2026-10-03";

  @MockitoBean private CourseMembershipPort memberships;
  @MockitoSpyBean private AuditRepository audit;
  private final AtomicBoolean down = new AtomicBoolean();
  private String requestId;

  @BeforeEach
  void seed() {
    down.set(false);
    requestId = UUID.randomUUID().toString();
    when(memberships.membership(any(), any(), any())).thenAnswer(call -> {
      if (down.get()) {
        throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Courses unavailable");
      }
      boolean own = COURSE.equals(call.getArgument(0)) && TEACHER.equals(call.getArgument(1));
      return new Membership(own ? "TEACHER" : "STUDENT", "ACTIVE", true, own);
    });
    jdbc.update("delete from llm.ai_call_log");
    row(COURSE, "GLOBAL", "tutor", true, "0.1000", 100, 20);
    row(COURSE, "USER", "rag", true, "0.2000", 200, 30);
    row(COURSE, "COURSE", "tutor", null, null, 50, null);
    row(COURSE, "USER", "tutor", false, "0.4000", 400, 40);
    row(OTHER, "GLOBAL", "tutor", true, "9.0000", 9000, 900);
  }

  private void row(UUID course, String scope, String domain, Boolean mode, String cost, Integer input, Integer output) {
    jdbc.update("insert into llm.ai_call_log (occurred_at,function_key,provider,model,domain,course_cohort_id,"
        + "user_id,course_ai_enabled,input_tokens,output_tokens,cost_usd,latency_ms,outcome,attempts,"
        + "credential_id,credential_scope) values (?,'TUTOR','fake','synthetic',?,?,?,?,?,?,?,100,'OK',1,"
        + "?,?::llm.provider_credential_scope)",
        Timestamp.from(Instant.parse("2026-10-02T12:00:00Z")), domain, course, TEACHER, mode, input, output,
        cost == null ? null : new BigDecimal(cost), UUID.randomUUID(), scope);
  }

  // Decisión del 2026-10-21: lo gastado con keys personales (USER) no es de la plataforma; queda fuera
  // de los totales y del desglose y se informa aparte en personal_keys.
  @Test
  void teacherSeesAllCredentialScopesOnlyInTheirCourseAndQueryIsAudited() throws Exception {
    var summary = body(human(BASE, TEACHER, "PROFESSOR"), 200);
    assertThat(summary.path("course_cohort_id").asText()).isEqualTo(COURSE.toString());
    assertThat(summary.path("calls").asInt()).isEqualTo(2);
    assertThat(summary.path("tokens_in").asInt()).isEqualTo(150);
    assertThat(summary.path("tokens_out").asInt()).isEqualTo(20);
    assertThat(summary.path("cost_usd").asText()).isEqualTo("0.1000");
    assertThat(summary.path("estimated").asBoolean()).isTrue();
    assertThat(summary.path("providers").get(0).path("calls").asInt()).isEqualTo(2);
    assertThat(summary.path("personal_keys").path("calls").asInt()).isEqualTo(1);
    assertThat(summary.path("personal_keys").path("tokens_in").asInt()).isEqualTo(200);
    assertThat(summary.path("personal_keys").path("cost_usd").asText()).isEqualTo("0.2000");
    assertThat(summary.has("available_usd")).isFalse();
    assertThat(summary.toString()).doesNotContain(OTHER.toString(), "user_id", "funds_usd");
    assertThat(jdbc.queryForObject("select count(*) from llm.audit_events where resource_id=?"
        + " and action='consumption.course.summary.queried' and actor_user_id=? and request_id=?",
        Integer.class, COURSE, TEACHER, requestId))
        .isPositive();
    assertThat(jdbc.queryForObject("select count(*) from llm.ai_call_log where course_cohort_id=? and cost_usd is null",
        Integer.class, COURSE)).isEqualTo(1);
    var all = body(human(BASE, TEACHER, "ADMIN").param("include_non_ai", "true"), 200);
    assertThat(all.path("calls").asInt()).isEqualTo(2);
    assertThat(all.path("cost_usd").asText()).isEqualTo("0.1000");
    assertThat(all.path("personal_keys").path("calls").asInt()).isEqualTo(2);
    assertThat(all.path("personal_keys").path("cost_usd").asText()).isEqualTo("0.6000");
    assertThat(body(asTeacher(get(BASE), COURSE), 200).path("calls").asInt()).isEqualTo(2);
  }

  @Test
  void domainsSeriesAndFiltersUseTheSameCohortPredicate() throws Exception {
    // Las keys personales quedan fuera de dominios y evolución; el filtro también se aplica a personal_keys.
    var domains = body(human(BASE + "/domains", TEACHER, "PROFESSOR"), 200);
    assertThat(domains.path("items")).hasSize(1);
    var rag = body(human(BASE, TEACHER, "PROFESSOR").param("domain", "rag").param("provider", "FAKE"), 200);
    assertThat(rag.path("calls").asInt()).isZero();
    assertThat(rag.path("personal_keys").path("calls").asInt()).isEqualTo(1);
    assertThat(rag.path("personal_keys").path("cost_usd").asText()).isEqualTo("0.2000");
    var series = body(human(BASE + "/timeseries", TEACHER, "PROFESSOR").param("granularity", "day"), 200);
    assertThat(series.path("points")).hasSize(3);
    assertThat(series.path("points").get(0).path("calls").asInt()).isZero();
    assertThat(series.path("points").get(1).path("calls").asInt()).isEqualTo(2);
    for (String granularity : new String[]{"week", "month"}) {
      var grouped = body(human(BASE + "/timeseries", TEACHER, "PROFESSOR")
          .param("granularity", granularity).param("domain", "tutor"), 200);
      assertThat(grouped.path("points")).hasSize(1);
      assertThat(grouped.path("points").get(0).path("calls").asInt()).isEqualTo(2);
    }
    var empty = body(human(BASE, TEACHER, "PROFESSOR").param("provider", "absent"), 200);
    assertThat(empty.path("calls").asInt()).isZero();
    assertThat(empty.path("providers")).isEmpty();
    assertThat(empty.path("estimated").asBoolean()).isTrue();
  }

  @Test
  void identityMembershipAndDependenciesFailClosedOnEveryEndpoint() throws Exception {
    for (String suffix : new String[]{"", "/domains", "/timeseries"}) {
      body(human(BASE + suffix, STRANGER, "PROFESSOR").param("granularity", "day"), 403);
      body(human(BASE + suffix, STRANGER, "STUDENT").param("granularity", "day"), 403);
      body(get(BASE + suffix).header("X-User-Roles", "ADMIN"), 401);
      body(human("/api/llm/courses/" + OTHER + "/ai-consumption" + suffix, TEACHER, "PROFESSOR"), 403);
      down.set(true);
      body(human(BASE + suffix, TEACHER, "PROFESSOR"), 503);
      down.set(false);
    }
    // ADMIN no depende de una membresía docente, pero sí de auditoría.
    down.set(true);
    body(human(BASE, STRANGER, "ADMIN"), 200);
    doThrow(new DataAccessResourceFailureException("synthetic audit outage")).when(audit)
        .record(startsWith("consumption.course."), anyString(), any(), any(), anyString());
    for (String suffix : new String[]{"", "/domains", "/timeseries"}) {
      var error = body(human(BASE + suffix, STRANGER, "ADMIN").param("granularity", "day"), 503);
      assertThat(error.toString()).doesNotContain("0.3000", "synthetic audit outage");
    }
  }

  @Test
  void aStudentPrincipalNeverBecomesATeacherThroughAnInconsistentMembershipReply() throws Exception {
    doReturn(new Membership("PROFESSOR", "ACTIVE", true, true)).when(memberships).membership(any(), any(), any());
    for (String suffix : new String[]{"", "/domains", "/timeseries"}) {
      body(human(BASE + suffix, STRANGER, "STUDENT").param("granularity", "day"), 403);
    }
    body(human("/api/llm/courses/" + COURSE + "/ai-budget", STRANGER, "STUDENT"), 403);
  }

  @Test
  void boundedFiltersRejectInvalidInputWithoutChangingGlobalAdminAccess() throws Exception {
    for (String[] pair : new String[][]{{"provider", "' OR true"}, {"domain", "anything"},
        {"from", "not-a-date"}, {"include_non_ai", "yes"}, {"from", "2020-01-01"}}) {
      body(human(BASE, TEACHER, "PROFESSOR").param(pair[0], pair[1]), 422);
    }
    body(human(BASE + "/timeseries", TEACHER, "PROFESSOR"), 422);
    body(human("/api/llm/courses/not-uuid/ai-consumption", TEACHER, "ADMIN"), 422);
    body(human("/api/llm/admin/consumption/summary", TEACHER, "PROFESSOR"), 403);
  }

  @Test
  void budgetAndStudentReadsKeepMandatoryAuditForTheHumanActor() throws Exception {
    String budget = "/api/llm/courses/" + COURSE + "/ai-budget";
    body(human(budget, TEACHER, "PROFESSOR"), 200);
    body(human(budget + "/students", TEACHER, "PROFESSOR"), 200);
    assertThat(jdbc.queryForObject("select count(*) from llm.audit_events where resource_id=?"
        + " and action in ('consumption.course-budget.queried','consumption.allocations.queried')"
        + " and actor_user_id=? and request_id=?", Integer.class, COURSE, TEACHER, requestId)).isEqualTo(2);
    doThrow(new DataAccessResourceFailureException("synthetic audit outage")).when(audit)
        .record(startsWith("consumption."), anyString(), any(), any(), anyString());
    body(human(budget, TEACHER, "PROFESSOR"), 503);
    body(human(budget + "/students", TEACHER, "PROFESSOR"), 503);
  }

  @Test
  @Transactional
  void onlyUnknownCostsRemainNullAndNeverBecomeAnExactFreeConsumption() throws Exception {
    UUID course = UUID.randomUUID();
    row(course, "GLOBAL", "rag", null, null, 70, null);
    // Fixture durable, no upgrade de datos desplegados. El rollback evita borrar un hecho append-only.
    jdbc.update("update llm.ai_call_log set attempt_state='OBSERVED', usage_quality='REPORTED', cost_quality='UNKNOWN',"
        + " gateway_operation_id=?, dispatch_deadline=occurred_at+interval '1 hour',attempt_sequence=1"
        + " where course_cohort_id=?", UUID.randomUUID(), course);
    var result = body(human("/api/llm/courses/" + course + "/ai-consumption", TEACHER, "ADMIN"), 200);
    assertThat(result.path("calls").asInt()).isEqualTo(1);
    assertThat(result.path("tokens_in").asInt()).isEqualTo(70);
    assertThat(result.path("tokens_out").asInt()).isZero();
    assertThat(result.path("cost_usd").asText()).isEqualTo("0.0000");
    assertThat(result.path("estimated").asBoolean()).isTrue();
    assertThat(jdbc.queryForObject("select count(*) from llm.ai_call_log where course_cohort_id=?"
        + " and cost_usd is null and cost_quality='UNKNOWN'",
        Integer.class, course)).isEqualTo(1);
  }

  @Test
  void failedPhysicalAttemptAndItsSuccessfulFallbackBothRemainInTheSubtotal() throws Exception {
    UUID course = UUID.randomUUID();
    row(course, "GLOBAL", "tutor", true, "0.0500", 10, 3);
    row(course, "COURSE", "tutor", true, "0.0800", 20, 5);
    row(course, "USER", "tutor", true, "0.0300", 30, 6);
    jdbc.update("update llm.ai_call_log set outcome='ERROR' where course_cohort_id=? and credential_scope='GLOBAL'", course);
    String path = "/api/llm/courses/" + course + "/ai-consumption";
    var summary = body(human(path, TEACHER, "ADMIN"), 200);
    assertThat(summary.path("calls").asInt()).isEqualTo(2);
    assertThat(summary.path("cost_usd").asText()).isEqualTo("0.1300");
    assertThat(summary.path("personal_keys").path("cost_usd").asText()).isEqualTo("0.0300");
    var domains = body(human(path + "/domains", TEACHER, "ADMIN"), 200);
    assertThat(domains.path("items").get(0).path("errors").asInt()).isEqualTo(1);
  }

  private static MockHttpServletRequestBuilder human(String path, UUID id, String role) {
    return get(path).header("X-Principal-Type", "user").header("X-User-Id", id.toString())
        .header("X-User-Roles", role);
  }

  private JsonNode body(MockHttpServletRequestBuilder request, int expected) throws Exception {
    var response = mvc.perform(request.header("X-Request-Id", requestId).param("from", FROM).param("to", TO))
        .andReturn().getResponse();
    assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(expected);
    return json.readTree(response.getContentAsString());
  }
}
