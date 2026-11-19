package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.support.GatewayHeaders;
import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.server.ResponseStatusException;

/** Saldo cosmético (LB1) de punta a punta: PostgreSQL/Flyway reales, mismos
 * endpoints y DTOs que el ledger, con el ejemplo acordado de la auditoría. */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@TestPropertySource(properties = {"llm.credits.balance-mode=COSMETIC",
    "llm.credits.cosmetic.usage-since=2026-01-01T00:00:00Z"})
class CosmeticCreditConsumptionIT extends AbstractIntegrationIT {
  private static final String OWN = "/api/llm/me/ai-consumption";
  private static final String ADMIN = "/api/llm/admin/consumption";
  private static final String PROVIDER = "cosmetic-it";
  private static final String PRICED = "priced-model";
  private static final Instant T0 = Instant.parse("2026-11-10T12:00:00Z");
  private static final String COURSE_ID = "course_cohort_id";
  private static final String STUDENT_ID = "student_id";
  private static final String CREDITS = "credits";
  private static final String BALANCE = "balance";
  private static final String ITEMS = "items";
  private UUID course;
  private UUID student;
  private UUID classmate;
  @MockitoBean
  private CourseMembershipPort memberships;

  @BeforeEach
  void cosmeticFixture() {
    course = UUID.randomUUID();
    student = UUID.randomUUID();
    classmate = UUID.randomUUID();
    ownCourse(course);
    when(memberships.membership(any(), any(), any())).thenAnswer(call -> {
      UUID cohort = call.getArgument(0);
      UUID user = call.getArgument(1);
      if (!course.equals(cohort)) {
        return new CourseMembershipPort.Membership(null, "ACTIVE", false, false);
      }
      if (TEACHER.equals(user)) {
        return new CourseMembershipPort.Membership("PROFESSOR_READ_ONLY", "ACTIVE", true, false);
      }
      return new CourseMembershipPort.Membership(student.equals(user) || classmate.equals(user) ? "STUDENT" : null,
          "ACTIVE", true, false);
    });
    jdbc.update("insert into llm.ai_model_price(provider,model,usd_per_1k_input,usd_per_1k_output,effective_from)"
        + " values (?,?,0.001,0.002,'2025-01-01T00:00:00Z') on conflict do nothing", PROVIDER, PRICED);
    jdbc.update("insert into llm.course_ai_budget(course_cohort_id,version,total_usd,created_by) values (?,1,10,?)", course, TEACHER);
    seedTheAgreedExample();
  }

  // 10.000 → Tutor −2.000 (turno de 3 llamadas) → −3.000 → Agente −2.000 → Tutor de 4.000 descuenta 3.000
  // → usos con saldo 0 sin movimiento → recarga +5.000 → Tutor −1.000. Más usos que nunca descuentan.
  private void seedTheAgreedExample() {
    assignment(student, 0, "0.1");
    call("tutor", 1, "turn-1", "TUTOR", PRICED, "0.015", null);
    call("tutor", 1, "turn-1", "MODERATOR", PRICED, "0.004", null);
    call("tutor", 1, "turn-1", "EMBEDDING", PRICED, "0.001", null);
    call("tutor", 2, "turn-2", "TUTOR", PRICED, "0.03", "GLOBAL");
    call("assistant", 3, "step-3", "CODE_AGENT", PRICED, "0.02", "COURSE");
    call("tutor", 4, "turn-4", "TUTOR", PRICED, "0.04", null);
    call("tutor", 5, "turn-5", "TUTOR", PRICED, "0.01", null);
    // Key propia del alumno: el turno completo no descuenta, ni su clasificador del sistema.
    call("assistant", 6, "own-key", "CODE_AGENT", PRICED, "0.05", "STUDENT");
    call("assistant", 6, "own-key", "MODERATOR", PRICED, "0.001", "GLOBAL");
    // Sin precio en ai_model_price (costo de respaldo del proveedor): no descuenta.
    call("tutor", 6, "unpriced", "TUTOR", "unpriced-model", "0.05", null);
    // Agente del curso y uso anterior a la fecha de corte: no descuentan.
    call("agent", 6, "course-agent", "AGENT", PRICED, "0.05", null);
    callAt("tutor", Instant.parse("2025-12-31T23:00:00Z"), "before-cutoff", PRICED, "0.05");
    topUp(student, 7, "0.15", "0.05");
    call("tutor", 8, "turn-8", "TUTOR", PRICED, "0.01", null);
    assignment(classmate, 9, "0.03");
  }

  @Test
  void studentSummaryCountsDownToZeroAndResumesAfterATopUpWithoutDebtOrReservations() throws Exception {
    var mine = response(human(get(OWN).param(COURSE_ID, course.toString()), student, "STUDENT"));
    var balance = mine.path(BALANCE);
    assertThat(credits(balance, "available")).isEqualTo("4000");
    assertThat(credits(balance, "consumed")).isEqualTo("11000");
    assertThat(credits(balance, "allocated")).isEqualTo("15000");
    assertThat(credits(balance, "reserved")).isEqualTo("0");
    assertThat(credits(balance, "debt")).isEqualTo("0");
    assertThat(credits(balance, "commitment_shortfall")).isEqualTo("0");
    assertThat(mine.path("recorded_totals").path("top_ups").path(CREDITS).asText()).isEqualTo("5000");
    var categories = mine.path("usage_by_category");
    assertThat(categories.size()).isEqualTo(2);
    assertThat(categories.get(0).path("domain").asText()).isEqualTo("assistant");
    assertThat(categories.get(0).path("used").path(CREDITS).asText()).isEqualTo("2000");
    assertThat(categories.get(1).path("domain").asText()).isEqualTo("tutor");
    assertThat(categories.get(1).path("used").path(CREDITS).asText()).isEqualTo("9000");
    assertThat(mine.path("availability").path("status").asText()).isEqualTo("NOT_ENFORCED");
    assertThat(mine.toString()).doesNotContain("usd", "actor_id", "request_id");
  }

  @Test
  void studentHistoryShowsOneMovementPerTurnPagesWithTheCursorAndHasNoReservations() throws Exception {
    var request = get(OWN + "/history").param(COURSE_ID, course.toString()).param("limit", "4");
    var first = response(human(request, student, "STUDENT"));
    var second = response(human(get(OWN + "/history").param(COURSE_ID, course.toString()).param("limit", "4")
        .param("cursor", first.path("next_cursor").asText()), student, "STUDENT"));
    assertThat(second.path("next_cursor").isNull()).isTrue();
    var rows = new ArrayList<JsonNode>();
    first.path(ITEMS).forEach(rows::add);
    second.path(ITEMS).forEach(rows::add);
    assertThat(rows).extracting(row -> row.path("posted_delta").path(CREDITS).asText())
        .containsExactly("-1000", "5000", "-3000", "-2000", "-3000", "-2000", "10000");
    assertThat(rows).extracting(row -> row.path("domain").asText(null))
        .containsExactly("tutor", null, "tutor", "assistant", "tutor", "tutor", null);
    assertThat(rows).extracting(row -> row.path("source").asText(null))
        .containsExactly(null, "PROFESSOR", null, null, null, null, "PROFESSOR");
    assertThat(rows.get(1).path("kind").asText()).isEqualTo("TOP_UP");
    assertThat(rows.get(0).path("kind").asText()).isEqualTo("CONSUMPTION");
    assertThat(rows.get(0).path("related_attempt_id").isNull()).isFalse();
    assertThat(rows.get(6).path("kind").asText()).isEqualTo("ALLOCATION");
    var reservations = response(human(get(OWN + "/history").param(COURSE_ID, course.toString())
        .param("view", "RESERVATIONS"), student, "STUDENT"));
    assertThat(reservations.path(ITEMS).size()).isZero();
    var invalid = call(human(get(OWN + "/history").param(COURSE_ID, course.toString()).param("cursor", "not-a-cursor"),
        student, "STUDENT"));
    assertThat(invalid.getStatus()).isEqualTo(422);
  }

  @Test
  void aMarketPurchaseIsLabelledAndAnInflowWithZeroBalanceResumesTheCountdown() throws Exception {
    jdbc.update("insert into llm.student_ai_allocation(course_cohort_id,student_id,allocated_usd,source,idempotency_key,"
        + "actor_service,credit_delta_usd,created_at) values (?,?,0.20,'MARKET_PURCHASE',?,'market-service',0.05,?)",
        course, student, UUID.randomUUID(), Timestamp.from(T0.plusSeconds(10 * 60)));
    var history = response(human(get(OWN + "/history").param(COURSE_ID, course.toString()).param("limit", "1"),
        student, "STUDENT"));
    assertThat(history.path(ITEMS).get(0).path("source").asText()).isEqualTo("MARKET");
    assertThat(history.path(ITEMS).get(0).path("posted_delta").path(CREDITS).asText()).isEqualTo("5000");
    var mine = response(human(get(OWN).param(COURSE_ID, course.toString()), student, "STUDENT"));
    assertThat(credits(mine.path(BALANCE), "available")).isEqualTo("9000");
  }

  @Test
  void professorListDetailHistoryAndCohortTotalsUseTheSameCosmeticBalance() throws Exception {
    String route = "/api/llm/courses/" + course + "/ai-consumption/credits";
    var report = response(human(get(route), TEACHER, "PROFESSOR"));
    var financial = report.path("financial").path(BALANCE);
    assertThat(credits(financial, "allocated")).isEqualTo("18000");
    assertThat(credits(financial, "available")).isEqualTo("7000");
    assertThat(credits(financial, "debt")).isEqualTo("0");
    assertThat(credits(financial, "commitment_shortfall")).isEqualTo("0");
    var detail = response(human(get(route + "/students/" + student), TEACHER, "PROFESSOR"));
    var mine = response(human(get(OWN).param(COURSE_ID, course.toString()), student, "STUDENT"));
    assertThat(detail.path(BALANCE).path("available").path("exact_credits"))
        .isEqualTo(mine.path(BALANCE).path("available").path("exact_credits"));
    var rows = response(human(get(route + "/students"), TEACHER, "PROFESSOR"));
    assertThat(rows.path(ITEMS).toString()).contains(student.toString(), classmate.toString());
    var own = response(human(get(route + "/history").param(STUDENT_ID, student.toString()), TEACHER, "PROFESSOR"));
    assertThat(own.path(ITEMS).size()).isEqualTo(7);
    var cohort = response(human(get(route + "/history").param("limit", "1"), TEACHER, "PROFESSOR"));
    assertThat(cohort.path(ITEMS).get(0).path(STUDENT_ID).asText()).isEqualTo(classmate.toString());
    var next = response(human(get(route + "/history").param("limit", "1").param("cursor",
        cohort.path("next_cursor").asText()), TEACHER, "PROFESSOR"));
    assertThat(next.path(ITEMS).get(0).path("domain").asText()).isEqualTo("tutor");
    assertThat(response(human(get(route + "/history").param("view", "RESERVATIONS"), TEACHER, "PROFESSOR"))
        .path(ITEMS).size()).isZero();
    assertThat(call(human(get(route), student, "STUDENT")).getStatus()).isEqualTo(403);
  }

  @Test
  void adminAccountHistoryAndPlatformSummaryNeverShowDebtOrReservations() throws Exception {
    var account = response(asHumanAdmin(get(ADMIN + "/credits").param(COURSE_ID, course.toString())
        .param(STUDENT_ID, student.toString())));
    assertThat(account.path(BALANCE).path("available").path("usd").asText()).isEqualTo("0.04000000");
    assertThat(account.path(BALANCE).path("debt").path("usd").asText()).isEqualTo("0.00000000");
    var history = response(asHumanAdmin(get(ADMIN + "/credits/history").param(COURSE_ID, course.toString())
        .param(STUDENT_ID, student.toString())));
    assertThat(history.path(ITEMS).size()).isEqualTo(7);
    var events = response(asHumanAdmin(get(ADMIN + "/credits/history").param(COURSE_ID, course.toString())
        .param(STUDENT_ID, student.toString()).param("view", "EVENTS")));
    assertThat(events.path(ITEMS).size()).isZero();
    var platform = response(asHumanAdmin(get(ADMIN + "/credits/platform")));
    var balance = platform.path("financial").path(BALANCE);
    assertThat(balance.path("reserved").path("usd").asText()).isEqualTo("0.00000000");
    assertThat(balance.path("debt").path("usd").asText()).isEqualTo("0.00000000");
    assertThat(balance.path("commitment_shortfall").path("usd").asText()).isEqualTo("0.00000000");
  }

  @Test
  void anUnavailableCoursesAuthorityAnswers503WithoutLeakingTheBalance() throws Exception {
    when(memberships.membership(any(), any(), any())).thenThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE));
    var unavailable = call(human(get(OWN).param(COURSE_ID, course.toString()), student, "STUDENT"));
    assertThat(unavailable.getStatus()).isEqualTo(503);
    assertThat(unavailable.getContentAsString()).contains("dependency_unavailable")
        .doesNotContain("\"balance\"", "usage_by_category", "exact_credits");
  }

  private void assignment(UUID who, int minute, String allocated) {
    jdbc.update("insert into llm.student_ai_allocation(course_cohort_id,student_id,allocated_usd,source,idempotency_key,"
        + "created_by,created_at) values (?,?,?,'PROFESSOR_ASSIGNMENT',?,?,?)", course, who, new BigDecimal(allocated),
        UUID.randomUUID(), TEACHER, Timestamp.from(T0.plusSeconds(minute * 60L)));
  }

  private void topUp(UUID who, int minute, String allocated, String delta) {
    jdbc.update("insert into llm.student_ai_allocation(course_cohort_id,student_id,allocated_usd,source,idempotency_key,"
        + "created_by,request_caller,credit_delta_usd,created_at) values (?,?,?,'PROFESSOR_TOP_UP',?,?,'it',?,?)", course, who,
        new BigDecimal(allocated), UUID.randomUUID(), TEACHER, new BigDecimal(delta), Timestamp.from(T0.plusSeconds(minute * 60L)));
  }

  private void call(String domain, int minute, String request, String function, String model, String cost, String scope) {
    jdbc.update("insert into llm.ai_call_log(occurred_at,function_key,provider,model,domain,course_cohort_id,user_id,"
        + "input_tokens,output_tokens,cost_usd,latency_ms,outcome,attempts,request_id,credential_scope)"
        + " values (?,?,?,?,?,?,?,10,5,?,1,'OK',1,?,cast(? as llm.provider_credential_scope))",
        Timestamp.from(T0.plusSeconds(minute * 60L)), function, PROVIDER, model, domain, course, student,
        new BigDecimal(cost), request, scope);
  }

  private void callAt(String domain, Instant at, String request, String model, String cost) {
    jdbc.update("insert into llm.ai_call_log(occurred_at,function_key,provider,model,domain,course_cohort_id,user_id,"
        + "input_tokens,output_tokens,cost_usd,latency_ms,outcome,attempts,request_id)"
        + " values (?,'TUTOR',?,?,?,?,?,10,5,?,1,'OK',1,?)",
        Timestamp.from(at), PROVIDER, model, domain, course, student, new BigDecimal(cost), request);
  }

  private static String credits(JsonNode balance, String field) {
    return balance.path(field).path(CREDITS).asText();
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
