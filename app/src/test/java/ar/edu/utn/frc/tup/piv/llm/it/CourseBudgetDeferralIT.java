package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.DeferredEvaluationRepository;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ClosedAttempt;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.EvaluationOutcome;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseBudgetGate;
import ar.edu.utn.frc.tup.piv.llm.application.worker.DeferredEvaluationRetryWorker;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** US #7901: con la bolsa del curso gastada el evaluador no invoca al modelo, deja el intento
 * esperando sin avisar una caída y lo evalúa una sola vez al reponerse, contra la base real. */
class CourseBudgetDeferralIT extends AbstractIntegrationIT {
  private static final String REASON = "COURSE_BUDGET_EXHAUSTED";

  @Autowired private AttemptEvaluationService evaluation;
  @Autowired private DeferredEvaluationRetryWorker worker;
  @Autowired private DeferredEvaluationRepository deferred;
  @Autowired private CourseBudgetGate gate;
  @Autowired private PlatformTransactionManager transactionManager;
  @Autowired private OrganizationScopeContext organizationScope;

  private final UUID course = UUID.randomUUID();
  private OrganizationScopeContext.Binding organizationBinding;

  @BeforeEach
  void cleanTheQueueAndTurnTheCutOn() {
    organizationBinding = organizationScope.bindOrganization(TestOrganization.ID);
    jdbc.update("DELETE FROM llm.event_outbox");
    jdbc.update("DELETE FROM llm.deferred_evaluation_resumptions");
    jdbc.update("DELETE FROM llm.deferred_evaluation_failures");
    jdbc.update("DELETE FROM llm.deferred_evaluations");
    jdbc.update("DELETE FROM llm.evaluator_incidents");
    jdbc.update(
        "INSERT INTO llm.course_organizations (course_id, organization_id) VALUES (?, ?)"
            + " ON CONFLICT (course_id) DO NOTHING",
        course,
        TestOrganization.ID);
    ReflectionTestUtils.setField(gate, "enabled", true);
  }

  /**
   * Servidor de token del starter: el proveedor de tokens de servicio lee el {@code exp} del
   * {@code access_token}, así que el token falso debe ser un JWT con ese claim.
   */
  private static final HttpServer SERVICE_TOKEN_STUB = startServiceTokenStub();

  private static HttpServer startServiceTokenStub() {
    try {
      HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
      server.createContext(
          "/token",
          exchange -> {
            byte[] body =
                ("{\"access_token\":\"" + serviceToken()
                        + "\",\"token_type\":\"Bearer\",\"expires_in\":3600}")
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
          });
      server.start();
      return server;
    } catch (IOException error) {
      throw new IllegalStateException("No se pudo levantar el stub de tokens de servicio", error);
    }
  }

  private static String serviceToken() {
    Base64.Encoder encoder = Base64.getUrlEncoder().withoutPadding();
    String header = encoder.encodeToString("{\"alg\":\"none\"}".getBytes(StandardCharsets.UTF_8));
    long expiresAt = Instant.now().getEpochSecond() + 3600;
    String payload =
        encoder.encodeToString(("{\"exp\":" + expiresAt + "}").getBytes(StandardCharsets.UTF_8));
    return header + "." + payload + ".it";
  }

  /**
   * El starter de autorización pide el token M2M a {@code authz.service-token.url}, que por
   * defecto apunta al Gateway ({@code api-gateway:8080}) y no existe en el test. Apuntarlo a
   * {@link #SERVICE_TOKEN_STUB} evita el 503 de Cursos al consultar la lista del docente.
   */
  @DynamicPropertySource
  static void serviceTokenFromTheLocalStub(DynamicPropertyRegistry registry) {
    registry.add(
        "authz.service-token.url",
        () -> "http://127.0.0.1:" + SERVICE_TOKEN_STUB.getAddress().getPort() + "/token");
  }

  @AfterEach
  void turnTheCutOff() {
    ReflectionTestUtils.setField(gate, "enabled", false);
    organizationBinding.close();
  }

  @Test
  void anAttemptOfACourseWithoutBudgetLeftWaitsAndTheModelIsNotCalled() {
    spentBudget(course);
    ClosedAttempt attempt = attemptOf(course);

    EvaluationOutcome outcome = evaluate(attempt);

    assertThat(outcome).isEqualTo(EvaluationOutcome.BUDGET_PENDING);
    var row = deferred.findByAttemptId(attempt.attemptId()).orElseThrow();
    assertThat(row.state()).isEqualTo("DEFERRED");
    assertThat(row.lastReason()).isEqualTo(REASON);
    assertThat(row.retryCount()).isZero();
    assertThat(row.attempt().transcript()).as("el intento no se pierde").isEqualTo(attempt.transcript());
    assertThat(nextRetryAt(attempt)).as("estacionado: ningún claim lo toma").isNull();
    assertThat(outbox("SCORE_DEFERRED", attempt)).as("no es una caída del evaluador").isZero();
    assertThat(outbox("SCORE_CALCULATED", attempt)).isZero();
    assertThat(count("SELECT count(*) FROM llm.evaluator_incidents")).isZero();
    assertThat(published(attempt)).isZero();
    assertThat(evaluatorCalls(course)).as("no se invocó al modelo").isZero();
  }

  @Test
  void theTeacherSeesTheWaitingAttemptWithItsReasonAndNothingOfTheAnswer() throws Exception {
    spentBudget(course);
    ClosedAttempt attempt = attemptOf(course);
    evaluate(attempt);

    JsonNode list =
        body(
            mvc.perform(asTeacher(get("/api/llm/courses/{c}/evaluations", course), course))
                .andExpect(status().isOk()));

    JsonNode item = list.get("items").get(0);
    assertThat(item.get("attempt_id").asText()).isEqualTo(attempt.attemptId().toString());
    assertThat(item.get("state").asText()).isEqualTo("DEFERRED");
    assertThat(item.get("last_reason").asText()).isEqualTo(REASON);
    assertThat(item.has("transcript")).isFalse();
    assertThat(list.toString()).doesNotContain("recursion");
  }

  @Test
  void whenTheBudgetIsReplenishedTheWaitingAttemptsAreEvaluatedOnceInArrivalOrder() {
    spentBudget(course);
    ClosedAttempt first = attemptOf(course);
    ClosedAttempt second = attemptOf(course);
    evaluate(first);
    evaluate(second);
    fixTotal(course, 2, "5.0000");

    worker.retryDue();
    worker.retryDue();

    for (ClosedAttempt attempt : new ClosedAttempt[] {first, second}) {
      assertThat(deferred.findByAttemptId(attempt.attemptId()).orElseThrow().state())
          .isEqualTo("COMPLETED");
      assertThat(published(attempt)).as("sin duplicar la evaluación").isEqualTo(1);
      assertThat(outbox("SCORE_CALCULATED", attempt)).isEqualTo(1);
      assertThat(outbox("SCORE_DEFERRED", attempt)).isZero();
    }
    assertThat(publishedAt(first)).isBeforeOrEqualTo(publishedAt(second));
  }

  @Test
  void aWaitingAttemptStaysParkedWhileTheBudgetIsSpentAndNeverConsumesRetries() {
    spentBudget(course);
    ClosedAttempt attempt = attemptOf(course);
    evaluate(attempt);

    worker.retryDue();
    // Otro proceso lo despierta justo antes de que alguien gaste lo que quedaba.
    deferred.wakeParked(course, REASON);
    worker.retryDue();
    worker.retryDue();

    var row = deferred.findByAttemptId(attempt.attemptId()).orElseThrow();
    assertThat(row.state()).isEqualTo("DEFERRED");
    assertThat(row.lastReason()).isEqualTo(REASON);
    assertThat(row.retryCount()).as("esperar la bolsa no cuenta como reintento").isZero();
    assertThat(nextRetryAt(attempt)).isNull();
    assertThat(published(attempt)).isZero();
  }

  @Test
  void withTheSwitchOffASpentBudgetDoesNotCutTheEvaluation() {
    ReflectionTestUtils.setField(gate, "enabled", false);
    spentBudget(course);
    ClosedAttempt attempt = attemptOf(course);

    EvaluationOutcome outcome = evaluate(attempt);

    assertThat(outcome).isEqualTo(EvaluationOutcome.COMPLETED);
    assertThat(published(attempt)).isEqualTo(1);
    assertThat(deferred.findByAttemptId(attempt.attemptId()).orElseThrow().state()).isEqualTo("COMPLETED");
  }

  @Test
  void aCourseWithoutAFixedTotalIsNeverCut() {
    ClosedAttempt attempt = attemptOf(course);

    EvaluationOutcome outcome = evaluate(attempt);

    assertThat(outcome).isEqualTo(EvaluationOutcome.COMPLETED);
    assertThat(published(attempt)).isEqualTo(1);
  }

  @Test
  void aCourseWithBudgetLeftIsEvaluatedAsBefore() {
    fixTotal(course, 1, "5.0000");
    ClosedAttempt attempt = attemptOf(course);

    EvaluationOutcome outcome = evaluate(attempt);

    assertThat(outcome).isEqualTo(EvaluationOutcome.COMPLETED);
    assertThat(published(attempt)).isEqualTo(1);
    assertThat(outbox("SCORE_CALCULATED", attempt)).isEqualTo(1);
  }

  private EvaluationOutcome evaluate(ClosedAttempt attempt) {
    return evaluation.evaluate(attempt);
  }

  private ClosedAttempt attemptOf(UUID courseId) {
    ArrayNode transcript = json.createArrayNode();
    transcript.addObject().put("role", "user").put("content", "el alumno pregunta por recursion");
    return new ClosedAttempt(
        UUID.randomUUID(), courseId, UUID.randomUUID(), UUID.randomUUID(), transcript);
  }

  /** Total de USD 0,0100 y un gasto registrado de USD 0,0100 en el curso. */
  private void spentBudget(UUID courseId) {
    fixTotal(courseId, 1, "0.0100");
    jdbc.update(
        "INSERT INTO llm.ai_call_log (occurred_at, organization_id, function_key, provider, model, domain,"
            + " course_cohort_id, course_ai_enabled, input_tokens, output_tokens, cost_usd,"
            + " latency_ms, outcome, attempts) VALUES (?, ?::uuid, 'TUTOR', 'fake', 'fake', 'tutor',"
            + " ?, true, 10, 10, ?, 5, 'OK', 1)",
        java.sql.Timestamp.from(Instant.now()),
        TestOrganization.ID,
        courseId,
        new BigDecimal("0.01000000"));
  }

  private void fixTotal(UUID courseId, int version, String totalUsd) {
    jdbc.update(
        "INSERT INTO llm.course_ai_budget (course_cohort_id, version, total_usd, reason,"
            + " created_by) VALUES (?, ?, ?, 'prueba', ?)",
        courseId,
        version,
        new BigDecimal(totalUsd),
        TEACHER);
  }

  private java.sql.Timestamp nextRetryAt(ClosedAttempt attempt) {
    return jdbc.queryForObject(
        "SELECT next_retry_at FROM llm.deferred_evaluations WHERE attempt_id = ?",
        java.sql.Timestamp.class,
        attempt.attemptId());
  }

  private Instant publishedAt(ClosedAttempt attempt) {
    return jdbc.queryForObject(
            "SELECT created_at FROM llm.published_evaluations WHERE attempt_id = ?",
            java.sql.Timestamp.class,
            attempt.attemptId())
        .toInstant();
  }

  private int evaluatorCalls(UUID courseId) {
    return count(
        "SELECT count(*) FROM llm.ai_call_log WHERE course_cohort_id = '"
            + courseId
            + "' AND domain = 'evaluator'");
  }

  private int outbox(String eventType, ClosedAttempt attempt) {
    return jdbc.queryForObject(
        "SELECT count(*) FROM llm.event_outbox WHERE event_type = ? AND message_key = ?",
        Integer.class,
        eventType,
        attempt.attemptId().toString());
  }

  private int published(ClosedAttempt attempt) {
    return jdbc.queryForObject(
        "SELECT count(*) FROM llm.published_evaluations WHERE attempt_id = ?",
        Integer.class,
        attempt.attemptId());
  }

  private int count(String sql) {
    return jdbc.queryForObject(sql, Integer.class);
  }
}
