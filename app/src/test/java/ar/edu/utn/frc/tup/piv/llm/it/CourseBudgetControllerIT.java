package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort.Membership;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseOwnershipPort;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.JdbcEconomicLedgerAdapter;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EconomicLedgerPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PhysicalAttemptPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCostLedgerPort;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicAccount;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.LogicalOperation;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.PhysicalEvidence;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.PriceSnapshot;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.TokenUsage;
import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.server.ResponseStatusException;

/** Etapa 4 (HU J): bolsa del curso y reparto del profesor, con Postgres real. */
@DisplayName("Bolsa de dinero de IA del curso y reparto entre alumnos")
// The mock bean gives this class its own context: closing it keeps the shared Postgres under
// max_connections for the ITs that run after this one.
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class CourseBudgetControllerIT extends AbstractIntegrationIT {

  private static final Path EXAMPLES = Path.of("..", "docs", "contracts", "examples", "consumo-ia");
  private static final UUID COURSE = UUID.fromString("c0a80101-0000-4000-8000-000000000001");
  private static final UUID OTHER_COURSE = UUID.fromString("c0a80101-0000-4000-8000-000000000002");
  private static final UUID S1 = UUID.fromString("7b1d6c1e-4d7a-4f4e-9a55-0c2f1d3b8a10");
  private static final UUID S2 = UUID.fromString("a41f7c33-92d0-4a6b-8c1e-3b5d7f9e2a64");
  private static final UUID S3 = UUID.fromString("e2b86d15-6c47-4f08-b9a3-1d4c8e7f5a20");
  private static final UUID OUTSIDER = UUID.fromString("99999999-9999-4999-8999-999999999999");
  private static final String ADMIN_BUDGET = "/api/llm/admin/courses/" + COURSE + "/ai-budget";
  private static final String BUDGET = "/api/llm/courses/" + COURSE + "/ai-budget";
  private static final String KEY = "Idempotency-Key";

  @MockitoBean private CourseMembershipPort memberships;
  @MockitoBean private CourseOwnershipPort ownership;
  @Autowired private JdbcEconomicLedgerAdapter ledger;

  private final AtomicBoolean coursesDown = new AtomicBoolean();

  @BeforeEach
  void seed() {
    coursesDown.set(false);
    org.mockito.Mockito.lenient()
        .when(ownership.verify(any(), any()))
        .thenAnswer(call -> TestOrganization.ID.equals(call.getArgument(1))
            ? CourseOwnershipPort.Ownership.OWNED
            : CourseOwnershipPort.Ownership.NOT_OWNED);
    var students = Set.of(S1, S2, S3);
    org.mockito.Mockito.when(memberships.membership(any(), any(), any()))
        .thenAnswer(
            call -> {
              UUID course = call.getArgument(0);
              UUID user = call.getArgument(1);
              if (coursesDown.get()) {
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Courses caido");
              }
              if (!COURSE.equals(course) || OUTSIDER.equals(user)) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "No pertenece");
              }
              if (TEACHER.equals(user)) {
                return new Membership("TEACHER", "ACTIVE", true, true);
              }
              return new Membership(
                  students.contains(user) || isExtraStudent(user) ? "STUDENT" : "OBSERVER",
                  "ACTIVE",
                  true,
                  false);
            });
    // Las dos tablas son append-only (V91): el trigger rechaza DELETE, no TRUNCATE.
    clearEconomicFixture();
    jdbc.update("delete from llm.idempotency_requests where operation like 'consumption.%'");
  }

  @AfterEach
  void clearEconomicFixture() {
    // Solo la base efímera de Testcontainers; no deja FKs financieros para la siguiente clase.
    jdbc.execute("truncate llm.gateway_economic_exposure_resolutions, llm.gateway_economic_initializations,"
        + " llm.gateway_economic_entries,"
        + " llm.gateway_economic_attempt_balances, llm.gateway_economic_requests, llm.gateway_economic_events,"
        + " llm.gateway_economic_operations, llm.gateway_economic_accounts, llm.ai_call_log,"
        + " llm.student_ai_allocation, llm.course_ai_budget");
  }

  private static boolean isExtraStudent(UUID user) {
    return user.toString().startsWith("5757");
  }

  private EconomicAccount financialOpening(UUID student, BigDecimal historical) {
    var account = new EconomicAccount(EconomicAccount.Kind.STUDENT, COURSE, student);
    ledger.open(new EconomicLedgerPort.AccountOpening(account, Instant.EPOCH, historical, "synthetic-financial-opening"));
    return account;
  }

  private void settleFinancialCost(UUID student, BigDecimal cost) {
    var account = financialOpening(student, BigDecimal.ZERO);
    var attribution = new AiCallAttribution(AiCallDomain.TUTOR, COURSE, student);
    var trace = new LogicalOperation.Trace("synthetic-financial-cost", "00-12345678901234567890123456789012-1234567890123456-01");
    Instant deadline = Instant.now().plusSeconds(60);
    BigDecimal maximum = cost.min(new BigDecimal("0.1"));
    var admitted = ledger.begin(new ProviderCostLedgerPort.Request(account,
        new LogicalOperation.Key("synthetic", "financial-fixture", UUID.randomUUID(), "a".repeat(64)), attribution,
        new ProviderCostLedgerPort.RequestTerms(maximum, BigDecimal.ZERO, deadline), trace));
    var operation = new PhysicalAttemptPort.Operation(UUID.randomUUID(), ModelFunction.TUTOR, attribution, trace);
    var attempt = new EconomicLedgerPort.Attempt(UUID.randomUUID(), 1,
        new EconomicLedgerPort.Target("synthetic", "financial-fixture", null),
        new PriceSnapshot(cost.multiply(BigDecimal.valueOf(1000)).stripTrailingZeros(), BigDecimal.ZERO,
            "synthetic-price", Instant.EPOCH));
    assertThat(ledger.authorize(admitted.claim(), new PhysicalAttemptPort.Request(operation, attempt, deadline), maximum)).isTrue();
    ledger.finish(admitted.claim());
    ledger.record(attempt.id(), new PhysicalEvidence(PhysicalEvidence.Outcome.VALID,
        new TokenUsage(1, 0, TokenUsage.Quality.REPORTED), 1));
  }

  @Test
  void personalAndInstitutionalPhysicalSpendAllowsReductionWithoutChangingTheFinancialBalance() throws Exception {
    fixTotal("10");
    call(assign(S1, "1", UUID.randomUUID().toString()));
    spend(S1, "4", true);
    spend(S1, "5", true);
    jdbc.update("update llm.ai_call_log set credential_scope='USER' where user_id=? and cost_usd=4", S1);
    jdbc.update("update llm.ai_call_log set domain='evaluator' where user_id=? and cost_usd=5", S1);
    String key = UUID.randomUUID().toString();
    String path = BUDGET + "/students/" + S1 + "/credit-allocation";
    var first = call(human(put(path), TEACHER, "PROFESSOR").header(KEY, key).content("{\"credits\":\"10000\"}"));
    var replay = call(human(put(path), TEACHER, "PROFESSOR").header(KEY, key).content("{\"credits\":\"10000\"}"));
    assertThat(first.getStatus()).as(first.getContentAsString()).isEqualTo(200);
    assertThat(readBody(replay)).isEqualTo(readBody(first));
    assertThat(allocationRows()).isEqualTo(2);
    var balance = readBody(call(human(get(BUDGET + "/students/" + S1 + "/balance"), TEACHER, "ADMIN")));
    assertThat(balance.get("settled_usd").asText()).isEqualTo("0.00000000");
    assertThat(balance.get("available_usd").asText()).isEqualTo("0.10000000");
  }

  @Test
  void lateFinancialDebtProtectsTheAbsoluteFloorAndAnIncrementalTopUpCoversIt() throws Exception {
    fixTotal("10");
    call(assign(S1, "1", UUID.randomUUID().toString()));
    settleFinancialCost(S1, new BigDecimal("1.3"));
    var rejected = call(assign(S1, "1.2", UUID.randomUUID().toString()));
    assertThat(rejected.getStatus()).isEqualTo(422);
    assertThat(readBody(rejected).get("minimum_usd").asText()).isEqualTo("1.3000");
    var topped = call(human(post(BUDGET + "/students/" + S1 + "/top-ups/credits"), TEACHER, "PROFESSOR")
        .header(KEY, UUID.randomUUID()).content("{\"credits\":\"30000\",\"reason\":\"synthetic debt coverage\"}"));
    assertThat(topped.getStatus()).as(topped.getContentAsString()).isEqualTo(200);
    var balance = readBody(call(human(get(BUDGET + "/students/" + S1 + "/balance"), TEACHER, "ADMIN")));
    assertThat(balance.get("available_usd").asText()).isEqualTo("0.00000000");
  }

  @Test
  void humanTeacherReadsAndAllocatesWithoutPretendingToBeAService() throws Exception {
    fixTotal("10");
    assertThat(call(human(get(BUDGET), TEACHER, "PROFESSOR")).getStatus()).isEqualTo(200);
    assertThat(call(human(get(BUDGET + "/students"), TEACHER, "PROFESSOR")).getStatus()).isEqualTo(200);
    var assigned = call(human(put(BUDGET + "/students/" + S1), TEACHER, "PROFESSOR")
        .header(KEY, UUID.randomUUID()).content("{\"allocated_usd\":\"1.0000\",\"reason\":\"Synthetic\"}"));
    assertThat(assigned.getStatus()).isEqualTo(200);
    var bulkAssigned = call(human(post(BUDGET + "/students/bulk"), TEACHER, "PROFESSOR")
        .header(KEY, UUID.randomUUID())
        .content("{\"student_ids\":[\"" + S2 + "\"],\"allocated_usd\":\"1.0000\"}"));
    assertThat(bulkAssigned.getStatus()).isEqualTo(200);
    assertThat(allocationRows()).isEqualTo(2);
  }

  @Test
  void humanAdminReadsAndWritesAndReadOnlyTeacherCannotWrite() throws Exception {
    fixTotal("10");
    assertThat(call(human(get(BUDGET), OUTSIDER, "ADMIN")).getStatus()).isEqualTo(200);
    assertThat(call(human(put(BUDGET + "/students/" + S1), OUTSIDER, "ADMIN")
        .header(KEY, UUID.randomUUID()).content("{\"allocated_usd\":\"1\"}")).getStatus()).isEqualTo(200);
    // Solo el actor pierde escritura: S2 conserva su membresía de alumno activo.
    org.mockito.Mockito.doReturn(new Membership("TEACHER", "ACTIVE", true, false))
        .when(memberships).membership(eq(COURSE), eq(TEACHER), any());
    assertThat(call(human(get(BUDGET), TEACHER, "PROFESSOR")).getStatus()).isEqualTo(200);
    assertThat(call(human(get(BUDGET + "/students"), TEACHER, "PROFESSOR")).getStatus()).isEqualTo(200);
    assertThat(call(human(put(BUDGET + "/students/" + S2), TEACHER, "PROFESSOR")
        .header(KEY, UUID.randomUUID()).content("{\"allocated_usd\":\"1\"}")).getStatus()).isEqualTo(403);
    assertThat(call(human(post(BUDGET + "/students/bulk"), TEACHER, "PROFESSOR")
        .header(KEY, UUID.randomUUID()).content("{\"student_ids\":[\"" + S2 + "\"],\"allocated_usd\":\"1\"}"))
        .getStatus()).isEqualTo(403);
    org.mockito.Mockito.verify(memberships, org.mockito.Mockito.never())
        .membership(eq(COURSE), eq(S2), any());
    assertThat(allocationRows()).isEqualTo(1);
  }

  @Test
  void humanOutsiderStudentAndCoursesOutageNeverGrantBudgetAdministration() throws Exception {
    fixTotal("10");
    assertBudgetDenied(OUTSIDER, "PROFESSOR", 403);
    assertBudgetDenied(S1, "STUDENT", 403);
    coursesDown.set(true);
    assertBudgetDenied(TEACHER, "PROFESSOR", 503);
    assertThat(allocationRows()).isZero();
  }

  private void assertBudgetDenied(UUID actor, String role, int status) throws Exception {
    assertThat(call(human(get(BUDGET), actor, role)).getStatus()).isEqualTo(status);
    assertThat(call(human(get(BUDGET + "/students"), actor, role)).getStatus()).isEqualTo(status);
    assertThat(call(human(put(BUDGET + "/students/" + S1), actor, role)
        .header(KEY, UUID.randomUUID()).content("{\"allocated_usd\":\"1\"}")).getStatus()).isEqualTo(status);
    assertThat(call(human(post(BUDGET + "/students/bulk"), actor, role).header(KEY, UUID.randomUUID())
        .content("{\"student_ids\":[\"" + S1 + "\"],\"allocated_usd\":\"1\"}")).getStatus()).isEqualTo(status);
  }

  @Test
  void financialAdminTopUpIsIncrementalIdempotentAndKeepsInformativeContract() throws Exception {
    fixTotal("10");
    call(assign(S1, "1", UUID.randomUUID().toString()));
    String path = BUDGET + "/students/" + S1;
    String key = UUID.randomUUID().toString();
    var request = human(post(path + "/top-ups"), TEACHER, "ADMIN").header(KEY, key)
        .content("{\"amount_usd\":\"0.2500\",\"reason\":\"synthetic extension\"}");
    var original = call(request);
    var replay = call(human(post(path + "/top-ups"), TEACHER, "ADMIN").header(KEY, key)
        .content("{\"amount_usd\":\"0.2500\",\"reason\":\"synthetic extension\"}"));
    assertThat(original.getStatus()).isEqualTo(200);
    assertThat(readBody(original).has("actor_service")).isTrue();
    assertThat(readBody(original).get("actor_service").isNull()).isTrue();
    assertThat(readBody(replay)).isEqualTo(readBody(original));
    var balance = readBody(call(human(get(path + "/balance"), TEACHER, "ADMIN")));
    assertThat(balance.get("allocated_usd").asText()).isEqualTo("1.25000000");
    assertThat(balance.get("available_usd").asText()).isEqualTo("1.25000000");
    assertThat(balance.get("enforcement").asText()).isEqualTo("OFF");
    assertThat(readBody(call(learner(get("/api/llm/me/ai-budget").param("course_cohort_id", COURSE.toString()), S1)))
        .get("enforcement").asText()).isEqualTo("INFORMATIVE");
    var conflict = call(human(post(path + "/top-ups"), TEACHER, "ADMIN").header(KEY, key)
        .content("{\"amount_usd\":\"0.5000\",\"reason\":\"synthetic extension\"}"));
    assertThat(conflict.getStatus()).isEqualTo(409);
    assertThat(readBody(conflict).get("error").asText()).isEqualTo("idempotency_conflict");
  }

  @Test
  void financialTeacherMustOwnTheCourseAndStudentCannotTopUp() throws Exception {
    fixTotal("10");
    String path = BUDGET + "/students/" + S1;
    String body = "{\"amount_usd\":\"0.2500\",\"reason\":\"synthetic extension\"}";
    assertThat(call(human(post(path + "/top-ups"), TEACHER, "PROFESSOR").header(KEY, UUID.randomUUID()).content(body))
        .getStatus()).isEqualTo(200);
    assertThat(call(human(post(path + "/top-ups"), OUTSIDER, "PROFESSOR").header(KEY, UUID.randomUUID()).content(body))
        .getStatus()).isEqualTo(403);
    assertThat(call(human(post(path + "/top-ups"), S1, "STUDENT").header(KEY, UUID.randomUUID()).content(body))
        .getStatus()).isEqualTo(403);
    coursesDown.set(true);
    assertThat(call(human(post(path + "/top-ups"), TEACHER, "PROFESSOR").header(KEY, UUID.randomUUID()).content(body))
        .getStatus()).isEqualTo(503);
  }

  @Test
  void creditAssignmentIsAbsoluteAndReplaysAcrossUsdRouteWithoutChangingLedger() throws Exception {
    fixTotal("1");
    String path = BUDGET + "/students/" + S1;
    String key = UUID.randomUUID().toString();
    var first = call(human(put(path + "/credit-allocation"), TEACHER, "PROFESSOR")
        .header(KEY, key).content("{\"credits\":\"50000\",\"reason\":\"Reparto\"}"));
    assertThat(first.getStatus()).isEqualTo(200);
    JsonNode body = readBody(first);
    assertThat(body.get("allocated").get("credits").asText()).isEqualTo("50000");
    assertThat(body.get("course_pool").get("available").get("credits").asText()).isEqualTo("50000");
    assertThat(first.getContentAsString()).doesNotContain("usd");
    var usdReplay = call(human(put(path), TEACHER, "PROFESSOR")
        .header(KEY, key).content("{\"allocated_usd\":\"0.5000\",\"reason\":\"Reparto\"}"));
    assertThat(usdReplay.getStatus()).isEqualTo(200);
    assertThat(allocationRows()).isEqualTo(1);
    var conflict = call(human(put(path + "/credit-allocation"), TEACHER, "PROFESSOR")
        .header(KEY, key).content("{\"credits\":\"60000\",\"reason\":\"Reparto\"}"));
    assertThat(conflict.getStatus()).isEqualTo(409);
    assertThat(readBody(conflict).get("error").asText()).isEqualTo("idempotency_conflict");
  }

  @Test
  void creditMinimumIsAnAcceptedWriteQuantumAfterEightDecimalConsumption() throws Exception {
    fixTotal("1");
    call(assign(S1, "1", UUID.randomUUID().toString()));
    spend(S1, "0.00015000", true);
    settleFinancialCost(S1, new BigDecimal("0.00015000"));
    String path = BUDGET + "/students/" + S1 + "/credit-allocation";
    var rejected = call(human(put(path), TEACHER, "PROFESSOR")
        .header(KEY, UUID.randomUUID()).content("{\"credits\":\"10\"}"));
    assertThat(rejected.getStatus()).isEqualTo(422);
    String minimum = readBody(rejected).get("minimum_credits").asText();
    assertThat(minimum).isEqualTo("20");
    var retried = call(human(put(path), TEACHER, "PROFESSOR")
        .header(KEY, UUID.randomUUID()).content("{\"credits\":\"" + minimum + "\"}"));
    assertThat(retried.getStatus()).isEqualTo(200);
    assertThat(readBody(retried).get("allocated").get("credits").asText()).isEqualTo("20");
  }

  @Test
  void creditTopUpOverThePoolReportsAWritableMaximumAfterEightDecimalCommitments() throws Exception {
    fixTotal("1");
    // Una reserva de USD 0.00005 deja la bolsa en 0.99995: los 99995 créditos exactos no son un
    // múltiplo de 10 aceptado por la escritura, así que el 409 debe informar 99990 y ese valor
    // tiene que servir para reintentar.
    UUID committedStudent = UUID.fromString("5757ffff-0000-4000-8000-00000000fff1");
    UUID account = UUID.randomUUID();
    UUID admission = UUID.randomUUID();
    jdbc.update("insert into llm.gateway_economic_accounts (id, kind, course_cohort_id, student_id,"
        + " cutoff, historical_debit_usd, evidence_reference)"
        + " values (?, 'STUDENT', ?, ?, clock_timestamp(), 0, 'it-writable-maximum')",
        account, COURSE, committedStudent);
    jdbc.update("insert into llm.gateway_economic_requests (id, account_id, caller, operation,"
        + " idempotency_key, fingerprint, domain, request_id, traceparent, claim_token,"
        + " initial_reserve_usd, remaining_reserve_usd, minimum_available_usd, deadline)"
        + " values (?, ?, 'it', 'writable-maximum', ?, ?, 'tutor', ?, ?, ?, 0.00005000, 0.00005000, 0,"
        + " clock_timestamp() + interval '1 hour')",
        admission, account, UUID.randomUUID(), "a".repeat(64), admission.toString(),
        "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01", UUID.randomUUID());
    try {
      var pool = readBody(call(human(get(BUDGET + "/credits"), TEACHER, "PROFESSOR")));
      assertThat(pool.get("available").get("exact_credits").asText()).isEqualTo("99995.000");
      assertThat(pool.get("distributable_credits").asText()).isEqualTo("99990");
      String path = BUDGET + "/students/" + S1 + "/top-ups/credits";
      var rejected = call(human(post(path), TEACHER, "PROFESSOR").header(KEY, UUID.randomUUID())
          .content("{\"credits\":\"100000\",\"reason\":\"Ampliación\"}"));
      assertThat(rejected.getStatus()).isEqualTo(409);
      String maximum = readBody(rejected).get("available_credits").asText();
      assertThat(maximum).isEqualTo("99990");
      var retried = call(human(post(path), TEACHER, "PROFESSOR").header(KEY, UUID.randomUUID())
          .content("{\"credits\":\"" + maximum + "\",\"reason\":\"Ampliación\"}"));
      assertThat(retried.getStatus()).isEqualTo(200);
      assertThat(readBody(retried).get("allocated").get("credits").asText()).isEqualTo("99990");
    } finally {
      // La reserva se cierra para no dejar bolsa consumida a las pruebas que comparten la cohorte.
      jdbc.update("update llm.gateway_economic_requests set remaining_reserve_usd = 0,"
          + " closed_at = clock_timestamp() where id = ?", admission);
    }
  }

  @Test
  void creditTopUpIsIncrementalIdempotentAndMatchesCreditBalance() throws Exception {
    fixTotal("1");
    String path = BUDGET + "/students/" + S1;
    call(human(put(path + "/credit-allocation"), TEACHER, "PROFESSOR")
        .header(KEY, UUID.randomUUID()).content("{\"credits\":\"50000\",\"reason\":\"Reparto\"}"));
    String key = UUID.randomUUID().toString();
    var request = human(post(path + "/top-ups/credits"), TEACHER, "PROFESSOR").header(KEY, key)
        .content("{\"credits\":\"10000\",\"reason\":\"Ampliación\"}");
    var first = call(request);
    var replay = call(human(post(path + "/top-ups/credits"), TEACHER, "PROFESSOR").header(KEY, key)
        .content("{\"credits\":\"10000\",\"reason\":\"Ampliación\"}"));
    var usdReplay = call(human(post(path + "/top-ups"), TEACHER, "PROFESSOR").header(KEY, key)
        .content("{\"amount_usd\":\"0.1000\",\"reason\":\"Ampliación\"}"));
    assertThat(first.getStatus()).isEqualTo(200);
    assertThat(readBody(replay)).isEqualTo(readBody(first));
    assertThat(readBody(usdReplay).get("id").asText()).isEqualTo(readBody(first).get("id").asText());
    assertThat(readBody(first).get("course_cohort_id").asText()).isEqualTo(COURSE.toString());
    assertThat(readBody(first).get("student_id").asText()).isEqualTo(S1.toString());
    assertThat(readBody(first).get("policy_version").asText()).isEqualTo("CREDITS_V1");
    assertThat(readBody(first).get("allocated").get("credits").asText()).isEqualTo("60000");
    assertThat(first.getContentAsString()).doesNotContain("usd");
    var balance = call(human(get(path + "/balance"), TEACHER, "PROFESSOR"));
    assertThat(readBody(balance).get("allocated_usd").asText()).isEqualTo("0.60000000");
    var studentCredits = call(human(get("/api/llm/me/ai-consumption")
        .param("course_cohort_id", COURSE.toString()), S1, "STUDENT"));
    assertThat(studentCredits.getStatus()).isEqualTo(200);
    assertThat(studentCredits.getContentAsString()).doesNotContain("usd");
    assertThat(readBody(studentCredits).get("balance").get("allocated")
        .get("credits").asText()).isEqualTo("60000");
    assertThat(allocationRows()).isEqualTo(2);
    var conflict = call(human(post(path + "/top-ups/credits"), TEACHER, "PROFESSOR").header(KEY, key)
        .content("{\"credits\":\"20000\",\"reason\":\"Ampliación\"}"));
    assertThat(conflict.getStatus()).isEqualTo(409);
    assertThat(readBody(conflict).get("error").asText()).isEqualTo("idempotency_conflict");
  }

  @Test
  void creditPoolReadsCanonicalCapacityWithoutCreatingAllocations() throws Exception {
    String path = BUDGET + "/credits";
    var empty = call(human(get(path), TEACHER, "PROFESSOR"));
    assertThat(empty.getStatus()).isEqualTo(200);
    assertThat(readBody(empty).get("configured").asBoolean()).isFalse();
    assertThat(readBody(empty).get("version").asInt()).isZero();
    assertThat(readBody(empty).get("distributable_credits").asText()).isEqualTo("0");
    // LB5: cohorte en TRACKING y canal de Mercado apagado por defecto.
    assertThat(readBody(empty).get("market_sales_enabled").asBoolean()).isFalse();
    fixTotal("1");
    call(human(post(BUDGET + "/students/" + S1 + "/top-ups/credits"), TEACHER, "PROFESSOR")
        .header(KEY, UUID.randomUUID()).content("{\"credits\":\"20000\",\"reason\":\"Prueba\"}"));
    var pool = call(human(get(path), TEACHER, "PROFESSOR"));
    assertThat(readBody(pool).get("total").get("credits").asText()).isEqualTo("100000");
    assertThat(readBody(pool).get("allocated").get("credits").asText()).isEqualTo("20000");
    assertThat(readBody(pool).get("available").get("credits").asText()).isEqualTo("80000");
    assertThat(readBody(pool).get("distributable_credits").asText()).isEqualTo("80000");
    assertThat(call(human(get(path), OUTSIDER, "ADMIN")).getStatus()).isEqualTo(200);
    assertThat(call(human(get(path), OUTSIDER, "PROFESSOR")).getStatus()).isEqualTo(403);
    assertThat(allocationRows()).isEqualTo(1);
  }

  @Test
  void bulkTopUpAddsOncePerDistinctStudentAndReplaysDurably() throws Exception {
    fixTotal("1");
    String path = BUDGET + "/students/bulk/top-ups/credits";
    String key = UUID.randomUUID().toString();
    String body = "{\"student_ids\":[\"" + S1 + "\",\"" + S2 + "\",\"" + S1
        + "\"],\"credits\":\"5000\",\"reason\":\"Ampliación\"}";
    var first = call(human(post(path), TEACHER, "PROFESSOR").header(KEY, key).content(body));
    assertThat(first.getStatus()).isEqualTo(200);
    assertThat(readBody(first).get("items").size()).isEqualTo(2);
    assertThat(readBody(first).get("total_delta").get("credits").asText()).isEqualTo("10000");
    assertThat(readBody(first).get("course_pool").get("available").get("credits").asText()).isEqualTo("90000");
    var replay = call(human(post(path), TEACHER, "PROFESSOR").header(KEY, key).content(body));
    assertThat(replay.getStatus()).isEqualTo(200);
    assertThat(readBody(replay)).isEqualTo(readBody(first));
    assertThat(allocationRows()).isEqualTo(2);
    var conflict = call(human(post(path), TEACHER, "PROFESSOR").header(KEY, key)
        .content(body.replace("5000", "6000")));
    assertThat(conflict.getStatus()).isEqualTo(409);
    assertThat(readBody(conflict).get("error").asText()).isEqualTo("idempotency_conflict");
  }

  @Test
  void bulkTopUpRejectsInsufficientPoolAndInactiveStudentWithoutPartialCredits() throws Exception {
    fixTotal("0.1");
    String path = BUDGET + "/students/bulk/top-ups/credits";
    var insufficient = call(human(post(path), TEACHER, "PROFESSOR").header(KEY, UUID.randomUUID())
        .content("{\"student_ids\":[\"" + S1 + "\",\"" + S2
            + "\"],\"credits\":\"6000\",\"reason\":\"Prueba\"}"));
    assertThat(insufficient.getStatus()).isEqualTo(409);
    assertThat(allocationRows()).isZero();
    var inactive = call(human(post(path), TEACHER, "PROFESSOR").header(KEY, UUID.randomUUID())
        .content("{\"student_ids\":[\"" + S1 + "\",\"" + OUTSIDER
            + "\"],\"credits\":\"1000\",\"reason\":\"Prueba\"}"));
    assertThat(inactive.getStatus()).isEqualTo(403);
    assertThat(allocationRows()).isZero();
    assertThat(call(human(post(path), TEACHER, "PROFESSOR").header(KEY, UUID.randomUUID())
        .content("{\"student_ids\":[],\"credits\":\"1000\",\"reason\":\"Prueba\"}"))
        .getStatus()).isEqualTo(422);
    assertThat(call(human(post(path), TEACHER, "PROFESSOR").header(KEY, UUID.randomUUID())
        .content("{\"student_ids\":[null],\"credits\":\"1000\",\"reason\":\"Prueba\"}"))
        .getStatus()).isEqualTo(422);
    assertThat(call(human(post(path), TEACHER, "PROFESSOR").header(KEY, UUID.randomUUID())
        .content("{\"student_ids\":[\"" + S1 + "\"],\"credits\":\"11\",\"reason\":\"Prueba\"}"))
        .getStatus()).isEqualTo(422);
    org.mockito.Mockito.doReturn(new Membership("TEACHER", "ACTIVE", true, false))
        .when(memberships).membership(eq(COURSE), eq(TEACHER), any());
    assertThat(call(human(post(path), TEACHER, "PROFESSOR").header(KEY, UUID.randomUUID())
        .content("{\"student_ids\":[\"" + S1 + "\"],\"credits\":\"1000\",\"reason\":\"Prueba\"}"))
        .getStatus()).isEqualTo(403);
    assertThat(allocationRows()).isZero();
  }

  @Test
  void creditTopUpStartsWithoutAllocationAndTwoKeysAccumulate() throws Exception {
    fixTotal("1");
    String path = BUDGET + "/students/" + S1 + "/top-ups/credits";
    for (String expected : List.of("2000", "7000")) {
      var result = call(human(post(path), TEACHER, "PROFESSOR").header(KEY, UUID.randomUUID())
          .content("{\"credits\":\"" + (expected.equals("2000") ? "2000" : "5000")
              + "\",\"reason\":\"Prueba incremental\"}"));
      assertThat(result.getStatus()).isEqualTo(200);
      assertThat(readBody(result).get("allocated").get("credits").asText()).isEqualTo(expected);
    }
    assertThat(allocationRows()).isEqualTo(2);
  }

  @Test
  void concurrentBulkTopUpsCannotSpendTheSameCapacity() throws Exception {
    fixTotal("0.1");
    String path = BUDGET + "/students/bulk/top-ups/credits";
    ExecutorService pool = Executors.newFixedThreadPool(2);
    CountDownLatch start = new CountDownLatch(1);
    List<Future<Integer>> results = new ArrayList<>();
    for (UUID student : List.of(S1, S2)) {
      results.add(pool.submit(() -> {
        start.await();
        return call(human(post(path), TEACHER, "PROFESSOR").header(KEY, UUID.randomUUID())
            .content("{\"student_ids\":[\"" + student
                + "\"],\"credits\":\"6000\",\"reason\":\"Prueba concurrente\"}")).getStatus();
      }));
    }
    start.countDown();
    var statuses = results.stream().map(result -> {
      try {
        return result.get();
      } catch (Exception exception) {
        throw new IllegalStateException(exception);
      }
    }).toList();
    pool.shutdown();
    assertThat(statuses).containsExactlyInAnyOrder(200, 409);
    assertThat(allocationRows()).isEqualTo(1);
  }

  @Test
  void bulkTopUpSpendsTheExactPoolAndThenRejectsWithoutPartialCredits() throws Exception {
    fixTotal("0.1");
    String path = BUDGET + "/students/bulk/top-ups/credits";
    // El chequeo agregado es el único bajo el lock: 2 × 5000 agota los 10000 exactos.
    var exact = call(human(post(path), TEACHER, "PROFESSOR").header(KEY, UUID.randomUUID())
        .content("{\"student_ids\":[\"" + S2 + "\",\"" + S1
            + "\"],\"credits\":\"5000\",\"reason\":\"Bolsa exacta\"}"));
    assertThat(exact.getStatus()).isEqualTo(200);
    var body = readBody(exact);
    assertThat(body.get("items").size()).isEqualTo(2);
    assertThat(body.get("items").get(0).get("allocated").get("credits").asText()).isEqualTo("5000");
    assertThat(body.get("items").get(1).get("allocated").get("credits").asText()).isEqualTo("5000");
    assertThat(body.get("course_pool").get("available").get("credits").asText()).isEqualTo("0");
    var over = call(human(post(path), TEACHER, "PROFESSOR").header(KEY, UUID.randomUUID())
        .content("{\"student_ids\":[\"" + S1 + "\",\"" + S2
            + "\"],\"credits\":\"10\",\"reason\":\"Sin bolsa\"}"));
    assertThat(over.getStatus()).isEqualTo(409);
    assertThat(allocationRows()).isEqualTo(2);
  }

  @Test
  void bulkCreditAssignmentIsAtomicAndUsesCanonicalCoursePool() throws Exception {
    fixTotal("1");
    String path = BUDGET + "/students/bulk/credit-allocation";
    var applied = call(human(post(path), TEACHER, "PROFESSOR").header(KEY, UUID.randomUUID())
        .content("{\"student_ids\":[\"" + S1 + "\",\"" + S2 + "\"],\"credits\":\"30000\"}"));
    assertThat(applied.getStatus()).isEqualTo(200);
    assertThat(readBody(applied).get("items").size()).isEqualTo(2);
    assertThat(readBody(applied).get("course_pool").get("available").get("credits").asText()).isEqualTo("40000");
    assertThat(allocationRows()).isEqualTo(2);
    var rejected = call(human(post(path), TEACHER, "PROFESSOR").header(KEY, UUID.randomUUID())
        .content("{\"student_ids\":[\"" + S2 + "\",\"" + S3 + "\"],\"credits\":\"50000\"}"));
    assertThat(rejected.getStatus()).isEqualTo(409);
    assertThat(readBody(rejected).get("available_credits").asText()).isEqualTo("40000");
    assertThat(rejected.getContentAsString()).doesNotContain("available_usd");
    assertThat(allocationRows()).isEqualTo(2);
  }

  @Test
  void creditCommandsRejectInvalidAmountsAndUnauthorizedCallersWithoutWriting() throws Exception {
    fixTotal("1");
    String path = BUDGET + "/students/" + S1;
    for (String invalid : new String[] {"0", "1", "11", "-10", "1.5"}) {
      var response = call(human(put(path + "/credit-allocation"), TEACHER, "PROFESSOR")
          .header(KEY, UUID.randomUUID()).content("{\"credits\":\"" + invalid + "\"}"));
      assertThat(response.getStatus()).isEqualTo(422);
      assertThat(readBody(response).get("error").asText()).isEqualTo("invalid_amount");
    }
    assertThat(call(human(put(path + "/credit-allocation"), S1, "STUDENT")
        .header(KEY, UUID.randomUUID()).content("{\"credits\":\"1000\"}")).getStatus()).isEqualTo(403);
    assertThat(call(human(post(path + "/top-ups/credits"), OUTSIDER, "PROFESSOR")
        .header(KEY, UUID.randomUUID()).content("{\"credits\":\"1000\",\"reason\":\"x\"}"))
        .getStatus()).isEqualTo(403);
    org.mockito.Mockito.doReturn(new Membership("TEACHER", "ACTIVE", true, false))
        .when(memberships).membership(eq(COURSE), eq(TEACHER), any());
    assertThat(call(human(post(path + "/top-ups/credits"), TEACHER, "PROFESSOR")
        .header(KEY, UUID.randomUUID()).content("{\"credits\":\"1000\",\"reason\":\"x\"}"))
        .getStatus()).isEqualTo(403);
    assertThat(call(human(put(path + "/credit-allocation"), OUTSIDER, "ADMIN")
        .header(KEY, UUID.randomUUID()).content("{\"credits\":\"1000\"}"))
        .getStatus()).isEqualTo(200);
    assertThat(allocationRows()).isEqualTo(1);
    coursesDown.set(true);
    org.mockito.Mockito.doThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Courses caído"))
        .when(memberships).membership(eq(COURSE), eq(TEACHER), any());
    assertThat(call(human(post(path + "/top-ups/credits"), TEACHER, "PROFESSOR")
        .header(KEY, UUID.randomUUID()).content("{\"credits\":\"1000\",\"reason\":\"x\"}"))
        .getStatus()).isEqualTo(503);
  }

  @Test
  void concurrentCreditAssignmentsCannotSpendTheSameCourseCapacity() throws Exception {
    fixTotal("1");
    ExecutorService pool = Executors.newFixedThreadPool(2);
    CountDownLatch start = new CountDownLatch(1);
    List<Future<Integer>> results = new ArrayList<>();
    for (UUID student : List.of(S1, S2)) {
      results.add(pool.submit(() -> {
        start.await();
        return call(human(put(BUDGET + "/students/" + student + "/credit-allocation"), TEACHER, "PROFESSOR")
            .header(KEY, UUID.randomUUID()).content("{\"credits\":\"60000\"}")).getStatus();
      }));
    }
    start.countDown();
    var statuses = results.stream().map(result -> {
      try {
        return result.get();
      } catch (Exception exception) {
        throw new IllegalStateException(exception);
      }
    }).toList();
    pool.shutdown();
    assertThat(statuses).containsExactlyInAnyOrder(200, 409);
    assertThat(allocatedSum()).isEqualByComparingTo("0.6000");
    assertThat(allocationRows()).isEqualTo(1);
  }

  @Test
  void financialSelfReadNeverGrantsCreditOrDisclosesAnotherStudent() throws Exception {
    fixTotal("10");
    call(assign(S1, "1", UUID.randomUUID().toString()));
    String path = "/api/llm/me/ai-economic-balance";
    var mine = call(human(get(path).param("course_cohort_id", COURSE.toString()), S1, "STUDENT"));
    assertThat(mine.getStatus()).isEqualTo(200);
    assertThat(readBody(mine).get("student_id").asText()).isEqualTo(S1.toString());
    assertThat(mine.getContentAsString()).doesNotContain(S2.toString());
    assertThat(call(human(get(path).param("course_cohort_id", COURSE.toString()), OUTSIDER, "STUDENT")).getStatus())
        .isEqualTo(403);
    assertThat(jdbc.queryForObject("select count(*) from llm.gateway_economic_initializations", Integer.class)).isZero();
    assertThat(allocationRows()).isEqualTo(1);
  }

  @Test
  void financialHistoryHasStableCursorAndRejectsInvalidLimitsAndAmounts() throws Exception {
    fixTotal("10");
    call(assign(S1, "1", UUID.randomUUID().toString()));
    String path = BUDGET + "/students/" + S1;
    var only = readBody(call(human(get(path + "/credits").param("limit", "1"), TEACHER, "ADMIN")));
    assertThat(only.get("items").size()).isEqualTo(1);
    assertThat(only.get("next_cursor").isNull()).isTrue();

    call(assign(S1, "2", UUID.randomUUID().toString()));
    var first = readBody(call(human(get(path + "/credits").param("limit", "1"), TEACHER, "ADMIN")));
    assertThat(first.get("items").size()).isEqualTo(1);
    String cursor = first.get("next_cursor").asText();
    assertThat(cursor).isEqualTo(first.get("items").get(0).path("id").asText());
    var next = readBody(call(human(get(path + "/credits").param("cursor", cursor).param("limit", "1"), TEACHER, "ADMIN")));
    assertThat(next.get("items")).isEqualTo(only.get("items"));
    assertThat(next.has("next_cursor")).isTrue();
    assertThat(next.get("next_cursor").isNull()).isTrue();
    assertThat(call(human(get(path + "/credits").param("limit", "101"), TEACHER, "ADMIN")).getStatus()).isEqualTo(422);
    assertThat(call(human(get(path + "/credits").param("cursor", UUID.randomUUID().toString()), TEACHER, "ADMIN"))
        .getStatus()).isEqualTo(422);
    assertThat(call(human(post(path + "/top-ups"), TEACHER, "ADMIN").header(KEY, UUID.randomUUID())
        .content("{\"amount_usd\":\"0\",\"reason\":\"synthetic extension\"}")).getStatus()).isEqualTo(422);
    assertThat(call(human(post(path + "/top-ups"), TEACHER, "ADMIN").header(KEY, UUID.randomUUID())
        .content("{\"amount_usd\":\"11\",\"reason\":\"synthetic extension\"}")).getStatus()).isEqualTo(409);
  }

  private static MockHttpServletRequestBuilder human(MockHttpServletRequestBuilder request, UUID id, String role) {
    return request.header("X-Principal-Type", "user").header("X-User-Id", id.toString())
        .header("X-User-Roles", role).contentType(MediaType.APPLICATION_JSON);
  }

  private static MockHttpServletRequestBuilder admin(MockHttpServletRequestBuilder request) {
    return request
        .header("X-Principal-Type", "service")
        .header("X-Service-Id", "backoffice-service")
        .header(
            "X-Service-Scopes",
            "llm.golden-set.manage llm.budget-admin.write llm.budget.read llm.budget.write")
        .header("X-Delegated-User", TEACHER.toString())
        .header("X-Actor-Id", TEACHER.toString())
        .header("X-User-Roles", "ADMIN")
        .contentType(MediaType.APPLICATION_JSON);
  }

  private static MockHttpServletRequestBuilder learner(
      MockHttpServletRequestBuilder request, UUID student) {
    return request
        .header("X-Principal-Type", "service")
        .header("X-Service-Id", "practice-service")
        .header("X-Service-Scopes", "llm.tutor.interact llm.my-budget.read")
        .header("X-Delegated-User", student.toString())
        .header("X-User-Roles", "STUDENT");
  }

  private MockHttpServletRequestBuilder teacher(MockHttpServletRequestBuilder request) {
    return asTeacher(request, COURSE)
        .with(mockRequest -> {
          mockRequest.removeHeader("X-Service-Scopes");
          mockRequest.addHeader(
              "X-Service-Scopes",
              "llm.golden-set.manage llm.rubric-template.manage llm.tutor.interact llm.rag.query"
                  + " llm.generator.manage llm.budget.read llm.budget.write");
          return mockRequest;
        });
  }

  private MockHttpServletResponse call(MockHttpServletRequestBuilder request) throws Exception {
    return mvc.perform(request).andReturn().getResponse();
  }

  private JsonNode readBody(MockHttpServletResponse response) throws Exception {
    return json.readTree(response.getContentAsString());
  }

  private MockHttpServletResponse fixTotal(String total) throws Exception {
    return call(admin(put(ADMIN_BUDGET)).content("{\"total_usd\":\"" + total + "\",\"reason\":\"Cupo\"}"));
  }

  private MockHttpServletRequestBuilder assign(UUID student, String amount, String key) {
    return teacher(put(BUDGET + "/students/" + student))
        .header(KEY, key)
        .content("{\"allocated_usd\":\"" + amount + "\",\"reason\":\"Reparto\"}");
  }

  private MockHttpServletRequestBuilder bulk(String amount, String key, UUID... students) {
    List<String> ids = new ArrayList<>();
    for (UUID student : students) {
      ids.add("\"" + student + "\"");
    }
    return teacher(post(BUDGET + "/students/bulk"))
        .header(KEY, key)
        .content("{\"student_ids\":[" + String.join(",", ids) + "],\"allocated_usd\":\"" + amount + "\"}");
  }

  private int allocationRows() {
    return jdbc.queryForObject("select count(*) from llm.student_ai_allocation", Integer.class);
  }

  private BigDecimal allocatedSum() {
    return jdbc.queryForObject(
        "select coalesce(sum(a), 0) from (select distinct on (student_id) allocated_usd as a"
            + " from llm.student_ai_allocation where course_cohort_id = ?"
            + " order by student_id, created_at desc) t",
        BigDecimal.class,
        COURSE);
  }

  private void spend(UUID student, String cost, boolean aiEnabled) {
    jdbc.update(
        "insert into llm.ai_call_log (occurred_at, function_key, provider, model, domain,"
            + " course_cohort_id, user_id, course_ai_enabled, input_tokens, output_tokens,"
            + " cost_usd, latency_ms, outcome, attempts) values (?, 'TUTOR', 'acme', 'm1', 'tutor',"
            + " ?, ?, ?, 10, 5, ?, 100, 'OK', 1)",
        Timestamp.from(Instant.now()),
        COURSE,
        student,
        aiEnabled,
        new BigDecimal(cost));
  }

  private static List<String> keys(JsonNode node) {
    var names = new ArrayList<String>();
    node.fieldNames().forEachRemaining(names::add);
    return names.stream().sorted().toList();
  }

  private JsonNode example(String file) throws Exception {
    return json.readTree(Files.readString(EXAMPLES.resolve(file)));
  }

  @Test
  @DisplayName("La migracion del presupuesto aplica: las dos tablas y los indices nuevos existen")
  void migrationCreatesTheTablesAndIndexes() {
    var indexes = jdbc.queryForList("select indexname from pg_indexes where schemaname = 'llm'", String.class);
    var tables =
        jdbc.queryForList(
            "select table_name from information_schema.tables where table_schema = 'llm'"
                + " and table_name in ('course_ai_budget', 'student_ai_allocation')",
            String.class);

    assertThat(tables).containsExactlyInAnyOrder("course_ai_budget", "student_ai_allocation");
    assertThat(indexes)
        .contains("student_ai_allocation_latest_idx", "ai_call_log_course_user_idx", "uq_course_ai_budget_version");
    assertThat(jdbc.queryForObject("select success from llm.flyway_schema_history where version = '84'", Boolean.class))
        .isTrue();
  }

  @Test
  @DisplayName("CA1: el ADMIN fija el total, queda versionado y auditado; el mismo total no suma version")
  void theAdminFixesTheTotalAndItIsVersionedAndAudited() throws Exception {
    var first = fixTotal("10");
    var again = fixTotal("10.0000");
    var raised = fixTotal("12.5");

    assertThat(first.getStatus()).isEqualTo(200);
    var body = readBody(first);
    assertThat(body.get("total_usd").asText()).isEqualTo("10.0000");
    assertThat(body.get("allocated_usd").asText()).isEqualTo("0.0000");
    assertThat(body.get("available_usd").asText()).isEqualTo("10.0000");
    assertThat(body.get("version").asInt()).isEqualTo(1);
    assertThat(body.get("enforcement").asText()).isEqualTo("INFORMATIVE");
    assertThat(body.get("updated_by").asText()).isEqualTo(TEACHER.toString());
    assertThat(readBody(again).get("version").asInt()).isEqualTo(1);
    assertThat(readBody(raised).get("version").asInt()).isEqualTo(2);
    assertThat(jdbc.queryForObject("select count(*) from llm.course_ai_budget", Integer.class)).isEqualTo(2);
    assertThat(
            jdbc.queryForObject(
                "select count(*) from llm.audit_events where action = 'consumption.course-budget.fixed'"
                    + " and details ->> 'course_cohort_id' = ?",
                Integer.class,
                COURSE.toString()))
        .isGreaterThanOrEqualTo(2);
  }

  @Test
  @DisplayName("Recomendacion 3: el ADMIN no puede bajar el total por debajo de lo ya asignado")
  void theTotalCannotDropBelowWhatIsAllocated() throws Exception {
    fixTotal("10");
    call(assign(S1, "6.4", UUID.randomUUID().toString()));

    var response = fixTotal("5");

    assertThat(response.getStatus()).isEqualTo(422);
    var problem = readBody(response);
    assertThat(problem.get("error").asText()).isEqualTo("invalid_amount");
    assertThat(problem.get("minimum_usd").asText()).isEqualTo("6.4000");
    assertThat(readBody(call(teacher(get(BUDGET)))).get("total_usd").asText()).isEqualTo("10.0000");
  }

  @Test
  @DisplayName("CA2 y CA3: asigna 0.10 a un alumno y la bolsa y el saldo por alumno se leen bien")
  void theTeacherAssignsADecimalAmountAndReadsTheBalance() throws Exception {
    fixTotal("10");
    spend(S1, "0.0450", true);

    var response = call(assign(S1, "0.10", UUID.randomUUID().toString()));

    assertThat(response.getStatus()).isEqualTo(200);
    var body = readBody(response);
    assertThat(body.get("student_id").asText()).isEqualTo(S1.toString());
    assertThat(body.get("allocated_usd").asText()).isEqualTo("0.1000");
    assertThat(body.get("consumed_usd").asText()).isEqualTo("0.0450");
    assertThat(body.get("remaining_usd").asText()).isEqualTo("0.0550");
    assertThat(body.get("minimum_usd").asText()).isEqualTo("0.0450");
    assertThat(body.get("course_pool").get("available_usd").asText()).isEqualTo("9.9000");
    var budget = readBody(call(teacher(get(BUDGET))));
    assertThat(budget.get("allocated_usd").asText()).isEqualTo("0.1000");
    assertThat(budget.get("consumed_usd").asText()).isEqualTo("0.0450");
    var students = readBody(call(teacher(get(BUDGET + "/students"))));
    assertThat(students.get("items")).hasSize(1);
    assertThat(students.get("items").get(0).get("remaining_usd").asText()).isEqualTo("0.0550");
  }

  @Test
  @DisplayName("Escenarios 1 y 2 de la HU: llega al total justo y 0,01 mas responde 409 sin cambios")
  void reachingTheTotalIsOkAndOneCentMoreIsRejected() throws Exception {
    fixTotal("10");
    call(assign(S1, "9.9", UUID.randomUUID().toString()));

    var exact = call(assign(S2, "0.10", UUID.randomUUID().toString()));
    var over = call(assign(S3, "0.01", UUID.randomUUID().toString()));

    assertThat(exact.getStatus()).isEqualTo(200);
    assertThat(readBody(exact).get("course_pool").get("available_usd").asText()).isEqualTo("0.0000");
    assertThat(over.getStatus()).isEqualTo(409);
    var problem = readBody(over);
    assertThat(problem.get("type").asText()).isEqualTo("urn:tpi:llm:problem:budget-exceeded");
    assertThat(problem.get("error").asText()).isEqualTo("budget_exceeded");
    assertThat(problem.get("available_usd").asText()).isEqualTo("0.0000");
    assertThat(allocatedSum()).isEqualByComparingTo("10.0000");
    assertThat(allocationRows()).isEqualTo(2);
  }

  @Test
  @DisplayName("Un curso sin bolsa tiene disponible cero y rechaza cualquier asignacion")
  void aCourseWithoutABudgetRejectsAssignments() throws Exception {
    var budget = readBody(call(teacher(get(BUDGET))));
    var response = call(assign(S1, "0.01", UUID.randomUUID().toString()));

    assertThat(budget.get("total_usd").asText()).isEqualTo("0.0000");
    assertThat(budget.get("version").asInt()).isZero();
    assertThat(response.getStatus()).isEqualTo(409);
    assertThat(readBody(response).get("available_usd").asText()).isEqualTo("0.0000");
  }

  @Test
  @DisplayName("CA8: menos de lo consumido, negativo o con 5 decimales responde 422 y no cambia nada")
  void invalidAmountsAreRejected() throws Exception {
    fixTotal("10");
    spend(S1, "0.9", true);
    financialOpening(S1, new BigDecimal("0.9"));

    var below = call(assign(S1, "0.50", UUID.randomUUID().toString()));
    var negative = call(assign(S2, "-1", UUID.randomUUID().toString()));
    var precise = call(assign(S2, "0.00001", UUID.randomUUID().toString()));

    assertThat(below.getStatus()).isEqualTo(422);
    var problem = readBody(below);
    assertThat(problem.get("type").asText()).isEqualTo("urn:tpi:llm:problem:invalid-amount");
    assertThat(problem.get("error").asText()).isEqualTo("invalid_amount");
    assertThat(problem.get("minimum_usd").asText()).isEqualTo("0.9000");
    assertThat(negative.getStatus()).isEqualTo(422);
    assertThat(precise.getStatus()).isEqualTo(422);
    assertThat(allocationRows()).isZero();
  }

  @Test
  @DisplayName("Reasignar un alumno reemplaza su monto: el tope usa el aumento neto")
  void reassigningReplacesTheAmountAndTheCapUsesTheNetIncrease() throws Exception {
    fixTotal("10");
    call(assign(S1, "9", UUID.randomUUID().toString()));

    var lower = call(assign(S1, "4", UUID.randomUUID().toString()));
    var other = call(assign(S2, "6", UUID.randomUUID().toString()));

    assertThat(lower.getStatus()).isEqualTo(200);
    assertThat(other.getStatus()).isEqualTo(200);
    assertThat(allocatedSum()).isEqualByComparingTo("10.0000");
    assertThat(readBody(call(teacher(get(BUDGET + "/students")))).get("items")).hasSize(2);
  }

  @Test
  @DisplayName("El masivo asigna a todos en una operacion y es atomico si uno falla")
  void theBulkIsAtomic() throws Exception {
    fixTotal("10");

    var ok = call(bulk("1.00", UUID.randomUUID().toString(), S1, S2, S3));
    var notStudent = call(bulk("1.00", UUID.randomUUID().toString(), S1, OUTSIDER));
    var tooMuch = call(bulk("4.00", UUID.randomUUID().toString(), S1, S2, S3));

    assertThat(ok.getStatus()).isEqualTo(200);
    var body = readBody(ok);
    assertThat(body.get("items")).hasSize(3);
    assertThat(body.get("course_pool").get("allocated_usd").asText()).isEqualTo("3.0000");
    assertThat(notStudent.getStatus()).isEqualTo(403);
    assertThat(tooMuch.getStatus()).isEqualTo(409);
    assertThat(allocationRows()).isEqualTo(3);
    assertThat(allocatedSum()).isEqualByComparingTo("3.0000");
  }

  @Test
  @DisplayName("CA5: misma clave y mismo cuerpo no duplica; con otro cuerpo responde 409")
  void idempotencyDoesNotDuplicate() throws Exception {
    fixTotal("10");
    String key = UUID.randomUUID().toString();

    var first = call(assign(S1, "2", key));
    var again = call(assign(S1, "2", key));
    var different = call(assign(S1, "3", key));

    assertThat(again.getStatus()).isEqualTo(200);
    assertThat(readBody(again)).isEqualTo(readBody(first));
    assertThat(allocationRows()).isEqualTo(1);
    assertThat(different.getStatus()).isEqualTo(409);
    assertThat(readBody(different).get("error").asText()).isEqualTo("idempotency_conflict");
    assertThat(allocationRows()).isEqualTo(1);
  }

  @Test
  @DisplayName("Un pedido rechazado libera la clave y se puede reintentar con la misma")
  void aRejectedRequestReleasesItsKey() throws Exception {
    String key = UUID.randomUUID().toString();
    var rejected = call(assign(S1, "1", key));
    fixTotal("10");

    var retried = call(assign(S1, "1", key));

    assertThat(rejected.getStatus()).isEqualTo(409);
    assertThat(retried.getStatus()).isEqualTo(200);
    assertThat(allocationRows()).isEqualTo(1);
  }

  @Test
  @DisplayName("Un usuario ADMIN con su sesion del Gateway fija el total y queda como autor")
  void anAdminUserFromTheGatewayFixesTheTotal() throws Exception {
    UUID adminUser = UUID.randomUUID();
    var response =
        call(
            put(ADMIN_BUDGET)
                .header("X-Principal-Type", "user")
                .header("X-User-Id", adminUser.toString())
                .header("X-User-Roles", "ADMIN")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"total_usd\":\"7\",\"reason\":\"Cupo\"}"));
    var professor =
        call(
            put(ADMIN_BUDGET)
                .header("X-Principal-Type", "user")
                .header("X-User-Id", UUID.randomUUID().toString())
                .header("X-User-Roles", "PROFESSOR")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"total_usd\":\"99\",\"reason\":\"x\"}"));

    assertThat(response.getStatus()).isEqualTo(200);
    assertThat(readBody(response).get("total_usd").asText()).isEqualTo("7.0000");
    assertThat(readBody(response).get("updated_by").asText()).isEqualTo(adminUser.toString());
    assertThat(professor.getStatus()).isEqualTo(403);
  }

  @Test
  @DisplayName("CA7: docente de otro curso, destinatario que no es alumno y no ADMIN reciben 403")
  void forbiddenCases() throws Exception {
    fixTotal("10");
    var otherCourse =
        call(
            asTeacher(put("/api/llm/courses/" + OTHER_COURSE + "/ai-budget/students/" + S1), OTHER_COURSE)
                .header(KEY, UUID.randomUUID().toString())
                .content("{\"allocated_usd\":\"1\"}"));
    var teacherAsRecipient = call(assign(TEACHER, "1", UUID.randomUUID().toString()));
    var outsider = call(assign(OUTSIDER, "1", UUID.randomUUID().toString()));
    var teacherSetsTotal =
        call(teacher(put(ADMIN_BUDGET)).content("{\"total_usd\":\"99\",\"reason\":\"x\"}"));
    var noIdentity = call(put(BUDGET + "/students/" + S1).contentType(MediaType.APPLICATION_JSON).content("{}"));

    assertThat(otherCourse.getStatus()).isEqualTo(403);
    assertThat(teacherAsRecipient.getStatus()).isEqualTo(403);
    assertThat(outsider.getStatus()).isEqualTo(403);
    assertThat(teacherSetsTotal.getStatus()).isEqualTo(403);
    assertThat(noIdentity.getStatus()).isEqualTo(401);
    assertThat(allocationRows()).isZero();
    assertThat(readBody(call(teacher(get(BUDGET)))).get("total_usd").asText()).isEqualTo("10.0000");
  }

  @Test
  @DisplayName("Courses caido responde 503 sin cambios y sin filtrar detalles")
  void coursesDownIs503() throws Exception {
    fixTotal("10");
    coursesDown.set(true);

    var assignment = call(assign(S1, "1", UUID.randomUUID().toString()));
    var read = call(teacher(get(BUDGET)));

    for (var response : List.of(assignment, read)) {
      assertThat(response.getStatus()).isEqualTo(503);
      var problem = readBody(response);
      assertThat(problem.get("type").asText()).isEqualTo("urn:tpi:llm:problem:dependency-unavailable");
      assertThat(problem.get("error").asText()).isEqualTo("dependency_unavailable");
      assertThat(response.getContentAsString()).doesNotContain("Courses caido");
    }
    assertThat(allocationRows()).isZero();
  }

  @Test
  @DisplayName("Parametros invalidos: UUID mal formado, clave ausente y alumnos vacios responden 422")
  void invalidParametersAre422() throws Exception {
    fixTotal("10");

    var badCourse = call(admin(put("/api/llm/admin/courses/no-es-uuid/ai-budget")).content("{\"total_usd\":\"1\",\"reason\":\"x\"}"));
    var noKey = call(teacher(put(BUDGET + "/students/" + S1)).content("{\"allocated_usd\":\"1\"}"));
    var noStudents = call(bulk("1", UUID.randomUUID().toString()));
    var noReason = call(admin(put(ADMIN_BUDGET)).content("{\"total_usd\":\"1\"}"));

    assertThat(readBody(badCourse).get("parameter").asText()).isEqualTo("course_cohort_id");
    assertThat(readBody(noKey).get("parameter").asText()).isEqualTo(KEY);
    assertThat(readBody(noStudents).get("parameter").asText()).isEqualTo("student_ids");
    assertThat(readBody(noReason).get("parameter").asText()).isEqualTo("reason");
    assertThat(List.of(badCourse, noKey, noStudents, noReason)).allMatch(r -> r.getStatus() == 422);
  }

  @Test
  @DisplayName("CA3: include_non_ai=false deja fuera lo gastado en un curso sin IA")
  void nonAiConsumptionOnlyCountsWhenAsked() throws Exception {
    fixTotal("10");
    call(assign(S1, "5", UUID.randomUUID().toString()));
    spend(S1, "0.3", false);

    var byDefault = readBody(call(teacher(get(BUDGET + "/students"))));
    var all = readBody(call(teacher(get(BUDGET + "/students").param("include_non_ai", "true"))));

    assertThat(byDefault.get("items").get(0).get("consumed_usd").asText()).isEqualTo("0.0000");
    assertThat(all.get("items").get(0).get("consumed_usd").asText()).isEqualTo("0.3000");
    assertThat(all.get("include_non_ai").asBoolean()).isTrue();
  }

  @Test
  @DisplayName("CA4: el alumno ve lo suyo y solo lo suyo; un no alumno recibe 403")
  void aStudentSeesOnlyTheirOwnBalance() throws Exception {
    fixTotal("10");
    call(assign(S1, "2", UUID.randomUUID().toString()));
    call(assign(S2, "3", UUID.randomUUID().toString()));
    spend(S1, "0.45", true);

    var mine = call(learner(get("/api/llm/me/ai-budget").param("course_cohort_id", COURSE.toString()), S1));
    var noAllocation = call(learner(get("/api/llm/me/ai-budget").param("course_cohort_id", COURSE.toString()), S3));
    var outsider = call(learner(get("/api/llm/me/ai-budget").param("course_cohort_id", COURSE.toString()), OUTSIDER));
    var badCourse = call(learner(get("/api/llm/me/ai-budget"), S1));

    assertThat(mine.getStatus()).isEqualTo(200);
    var body = readBody(mine);
    assertThat(body.get("allocated_usd").asText()).isEqualTo("2.0000");
    assertThat(body.get("consumed_usd").asText()).isEqualTo("0.4500");
    assertThat(body.get("remaining_usd").asText()).isEqualTo("1.5500");
    assertThat(body.get("enforcement").asText()).isEqualTo("INFORMATIVE");
    assertThat(mine.getContentAsString()).doesNotContain(S2.toString()).doesNotContain("3.0000");
    assertThat(readBody(noAllocation).get("allocated_usd").asText()).isEqualTo("0.0000");
    assertThat(outsider.getStatus()).isEqualTo(403);
    assertThat(badCourse.getStatus()).isEqualTo(422);
  }

  @Test
  @DisplayName("La forma de las respuestas coincide con los ejemplos del contrato")
  void theShapesMatchTheContractExamples() throws Exception {
    var put = readBody(fixTotal("10"));
    var single = readBody(call(assign(S1, "2", UUID.randomUUID().toString())));
    spend(S1, "0.45", true);
    var list = readBody(call(teacher(get(BUDGET + "/students"))));
    var mine = readBody(call(learner(get("/api/llm/me/ai-budget").param("course_cohort_id", COURSE.toString()), S1)));
    var exceeded = readBody(call(assign(S2, "11", UUID.randomUUID().toString())));
    spend(S3, "0.9", true);
    financialOpening(S3, new BigDecimal("0.9"));
    var below = readBody(call(assign(S3, "0.1", UUID.randomUUID().toString())));

    assertThat(keys(put)).isEqualTo(keys(example("course-budget.json")));
    assertThat(keys(single)).isEqualTo(keys(example("student-assign-response.json")));
    assertThat(keys(single.get("course_pool"))).isEqualTo(keys(example("student-assign-response.json").get("course_pool")));
    assertThat(keys(list)).isEqualTo(keys(example("course-students-budget.json")));
    assertThat(keys(list.get("items").get(0))).isEqualTo(keys(example("course-students-budget.json").get("items").get(0)));
    assertThat(keys(mine)).isEqualTo(keys(example("me-budget.json")));
    assertThat(keys(exceeded)).isEqualTo(keys(example("problem-409-budget-exceeded.json")));
    assertThat(keys(below)).isEqualTo(keys(example("problem-422-below-consumed.json")));
    assertThat(put.get("updated_at").asText()).endsWith("Z");
  }

  @Test
  @DisplayName("CA9: asignaciones simultaneas nunca superan el total de la bolsa")
  void concurrentAssignmentsNeverExceedTheTotal() throws Exception {
    fixTotal("1.00");
    int attempts = 12;
    List<UUID> students = new ArrayList<>();
    for (int i = 0; i < attempts; i++) {
      students.add(UUID.fromString("5757%04d-0000-4000-8000-000000000001".formatted(i)));
    }
    ExecutorService pool = Executors.newFixedThreadPool(attempts);
    CountDownLatch start = new CountDownLatch(1);
    List<Future<Integer>> results = new ArrayList<>();
    for (UUID student : students) {
      results.add(
          pool.submit(
              () -> {
                start.await();
                return call(assign(student, "0.30", UUID.randomUUID().toString())).getStatus();
              }));
    }
    start.countDown();
    int accepted = 0;
    int rejected = 0;
    for (Future<Integer> result : results) {
      int status = result.get();
      if (status == 200) {
        accepted++;
      } else if (status == 409) {
        rejected++;
      }
    }
    pool.shutdown();

    assertThat(accepted).isEqualTo(3);
    assertThat(rejected).isEqualTo(attempts - 3);
    assertThat(allocatedSum()).isEqualByComparingTo("0.90");
    assertThat(allocationRows()).isEqualTo(3);
  }
}
