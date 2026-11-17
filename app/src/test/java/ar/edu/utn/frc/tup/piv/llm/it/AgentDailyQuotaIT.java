package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.application.service.agent.QuotaExceededException;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.QuotaRegistry;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayBudget;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * HU #372 · TG-710: cuota diaria en memoria de menciones al @agente, de punta a punta (app completa,
 * PostgreSQL real, proveedor {@code fake}). El reloj es un {@link MutableClock} {@code @Primary}:
 * ningún test espera tiempo real. "El proveedor no recibe la llamada" se observa con el contador de
 * llamadas de {@link GatewayBudget} para AGENT (la función propia del agente desde V276), que el AI Gateway incrementa en cada invocación.
 */
@Import(AgentDailyQuotaIT.FixedClockConfig.class)
@org.springframework.test.context.TestPropertySource(properties = "llm.tutor.quota-enabled=false")
class AgentDailyQuotaIT extends AbstractIntegrationIT {

  private static final String MENTIONS = "/api/llm/v1/agent/mentions";
  private static final String TUTOR = "/api/llm/tutor/interactions";
  private static final int AGENT_DAILY_LIMIT = 20;
  private static final int TUTOR_DAILY_LIMIT = 60;
  private static final Instant NOON = Instant.parse("2026-09-27T12:00:00Z");

  @TestConfiguration
  static class FixedClockConfig {
    @Bean
    @Primary
    MutableClock testClock() {
      return new MutableClock(NOON);
    }
  }

  @Autowired MutableClock clock;
  @Autowired QuotaRegistry quotas;
  @Autowired GatewayBudget budget;

  private GatewayBudget.Limit agentLimit;
  private UUID cohort;

  @BeforeEach
  void aislarEstadoEnMemoria() throws Exception {
    clock.set(NOON);
    quotas.resetAll();
    // GatewayBudgetRestorer loads today's real usage from ai_call_log at context startup, and that
    // table is shared by every IT in the fork: zero the counters so the TUTOR budget never starts
    // exhausted by earlier classes.
    budget.restore(List.of());
    agentLimit = budget.snapshot(ModelFunction.AGENT).limit();
    cohort = UUID.randomUUID();
    indexarMaterial(cohort);
  }

  @AfterEach
  void restaurarPresupuesto() {
    budget.setLimit(ModelFunction.AGENT, agentLimit);
  }

  @Test
  @DisplayName(
      "Escenario 1 (CA1, CA2) — Dado un alumno que ya usó sus 20 menciones del día, cuando menciona"
          + " al agente por 21.ª vez a las 23:59:30 UTC, entonces recibe 429 problem+json"
          + " quota_exceeded de la función agent con Retry-After=30 y el proveedor no es invocado")
  void mencionVeintiunoRecibe429ConRetryAfterHastaMedianoche() throws Exception {
    clock.set(Instant.parse("2026-09-27T23:59:30Z"));
    String student = "alumno-" + UUID.randomUUID();
    agotarCuotaDelAgente(student);
    int llamadasAlProveedor = llamadasAgente();

    MockHttpServletResponse response =
        mencionar(student).andExpect(status().isTooManyRequests()).andReturn().getResponse();

    assertThat(response.getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
    var problem = json.readTree(response.getContentAsString());
    assertThat(problem.path("status").asInt()).isEqualTo(429);
    assertThat(problem.path("type").asText()).isEqualTo("urn:tpi:llm:problem:quota-exceeded");
    assertThat(problem.path("title").asText()).isEqualTo("Cuota diaria agotada");
    assertThat(problem.path("error").asText()).isEqualTo("quota_exceeded");
    assertThat(problem.path("function").asText()).isEqualTo(QuotaRegistry.FUNCTION_AGENT);
    assertThat(problem.path("detail").asText())
        .isEqualTo("Agotaste las consultas diarias del agente. Podés reintentar en 30 segundos.");
    assertThat(response.getHeader(HttpHeaders.RETRY_AFTER))
        .isEqualTo(String.valueOf(segundosHastaMedianocheUtc(clock)))
        .isEqualTo("30");
    assertThat(QuotaRetryAfterContract.verify(response, json)).isTrue();
    assertThat(llamadasAgente()).isEqualTo(llamadasAlProveedor);
  }

  @Test
  @DisplayName(
      "Escenario 2 (CA4) — Dado un alumno con cuota disponible, cuando menciona al agente,"
          + " entonces la mención responde 2xx (no 429) y sí llega al proveedor")
  void mencionDentroDeLaCuotaNoResponde429() throws Exception {
    String student = "alumno-" + UUID.randomUUID();
    int llamadasAlProveedor = llamadasAgente();

    mencionar(student).andExpect(status().is2xxSuccessful());

    assertThat(llamadasAgente()).isEqualTo(llamadasAlProveedor + 1);
    assertThat(quotas.getRemaining(QuotaRegistry.FUNCTION_AGENT, student))
        .isEqualTo(AGENT_DAILY_LIMIT - 1);
  }

  @Test
  @DisplayName(
      "Escenario 3 (CA3) — Dado que la función del agente agotó su presupuesto en memoria del gateway,"
          + " cuando un alumno con cuota menciona al agente, entonces recibe 429 budget_exceeded"
          + " con la función y SIN cabecera Retry-After")
  void presupuestoAgotadoResponde429SinRetryAfter() throws Exception {
    budget.setLimit(ModelFunction.AGENT, new GatewayBudget.Limit(0, agentLimit.maxCostUsd()));

    MockHttpServletResponse response =
        mencionar("alumno-" + UUID.randomUUID())
            .andExpect(status().isTooManyRequests())
            .andReturn()
            .getResponse();

    var problem = json.readTree(response.getContentAsString());
    assertThat(problem.path("error").asText()).isEqualTo("budget_exceeded");
    assertThat(problem.path("function").asText()).isEqualTo("agent");
    assertThat(response.getHeader(HttpHeaders.RETRY_AFTER)).isNull();
    assertThat(QuotaRetryAfterContract.verify(response, json)).isFalse();
  }

  @Test
  @DisplayName(
      "CA5 — Dado un alumno que ya envió 60 mensajes al tutor y agotó las menciones al agente,"
          + " cuando vuelve a escribirle al tutor, entonces no recibe el 429 quota_exceeded y el"
          + " tutor no descuenta ningún contador de cuota diaria")
  void tutorNoRespondeElCuatrocientosVeintinueveDeCuota() throws Exception {
    UUID learner = UUID.randomUUID();
    String student = learner.toString();
    agotarCuotaDelAgente(student);

    for (int i = 0; i <= TUTOR_DAILY_LIMIT; i++) {
      MockHttpServletResponse response =
          mvc.perform(
                  practiceAs(learner, post(TUTOR))
                      .header("Idempotency-Key", UUID.randomUUID().toString())
                      .content(interaccionTutor(learner, i)))
              .andReturn()
              .getResponse();
      assertThat(response.getStatus()).as("mensaje %d al tutor", i + 1).isEqualTo(200);
    }

    assertThat(quotas.getRemaining(QuotaRegistry.FUNCTION_TUTOR, student))
        .isEqualTo(TUTOR_DAILY_LIMIT);
    assertThat(quotas.getRemaining(QuotaRegistry.FUNCTION_AGENT, student)).isZero();
  }

  @Test
  @DisplayName(
      "Recuperación — Dado un alumno con la cuota del agente agotada a las 23:59:30 UTC, cuando el"
          + " reloj pasa la medianoche UTC, entonces la misma mención vuelve a responder 2xx")
  void pasadaLaMedianocheUtcLaCuotaSeReinicia() throws Exception {
    clock.set(Instant.parse("2026-09-27T23:59:30Z"));
    String student = "alumno-" + UUID.randomUUID();
    agotarCuotaDelAgente(student);
    // El 429 de ese instante ya lo prueba el Escenario 1; acá una segunda mención HTTP del mismo
    // alumno la cortaría el cooldown anti-flood (tiempo real), no la cuota.
    assertThatThrownBy(() -> quotas.consume(QuotaRegistry.FUNCTION_AGENT, student))
        .isInstanceOf(QuotaExceededException.class);

    clock.set(Instant.parse("2026-09-28T00:00:01Z"));

    mencionar(student).andExpect(status().is2xxSuccessful());
    assertThat(quotas.getRemaining(QuotaRegistry.FUNCTION_AGENT, student))
        .isEqualTo(AGENT_DAILY_LIMIT - 1);
  }

  @Test
  @DisplayName(
      "Contrato Retry-After — Dado un 429 quota_exceeded en distintos momentos del día, cuando se"
          + " inspecciona la respuesta, entonces siempre trae Retry-After > 0 igual al retry_after"
          + " del body")
  void todo429DeCuotaCumpleElContratoDeRetryAfter() throws Exception {
    for (String instante :
        new String[] {"2026-09-27T00:00:00Z", "2026-09-27T12:00:00Z", "2026-09-27T23:59:59Z"}) {
      clock.set(Instant.parse(instante));
      String student = "alumno-" + UUID.randomUUID();
      agotarCuotaDelAgente(student);
      MockHttpServletResponse response = mencionar(student).andReturn().getResponse();
      assertThat(QuotaRetryAfterContract.verify(response, json))
          .as("a las %s la respuesta tiene que ser un 429 quota_exceeded", instante)
          .isTrue();
      assertThat(response.getHeader(HttpHeaders.RETRY_AFTER))
          .isEqualTo(String.valueOf(segundosHastaMedianocheUtc(clock)));
    }
  }

  // ─── helpers ──────────────────────────────────────────────────────────────

  /**
   * Deja al alumno con sus 20 menciones del día usadas, llamando a {@link QuotaRegistry#consume}
   * igual que {@code AgentMentionService} en cada mención. No se hacen 20 menciones HTTP porque el
   * cooldown anti-flood de {@code RagQueryGuardrail} (1,2 s por alumno, con {@code Instant.now()})
   * corta con 400 la segunda mención del mismo alumno antes del control de cuota, y esperar tiempo
   * real está prohibido. Por eso cada test hace UNA sola mención HTTP por alumno.
   */
  private void agotarCuotaDelAgente(String student) {
    for (int i = 0; i < AGENT_DAILY_LIMIT; i++) {
      quotas.consume(QuotaRegistry.FUNCTION_AGENT, student);
    }
    assertThat(quotas.getRemaining(QuotaRegistry.FUNCTION_AGENT, student)).isZero();
  }

  /** Cada mención va en un hilo propio: el circuit breaker anti-bucle es por hilo, no por alumno. */
  private org.springframework.test.web.servlet.ResultActions mencionar(String student)
      throws Exception {
    String body =
        json.writeValueAsString(
            java.util.Map.of(
                "message_id", "msg-" + UUID.randomUUID(),
                "cohort_id", cohort.toString(),
                "thread_id", "thread-" + UUID.randomUUID(),
                "sender_role", "student",
                "student_id", student,
                "text", "@agente ¿de qué trata el documento?"));
    return mvc.perform(
        post(MENTIONS)
            .header("X-Principal-Type", "service")
            .header("X-Service-Id", "chat-service")
            .header("X-Service-Scopes", "llm.agent.mention")
            .header("X-Request-Id", UUID.randomUUID().toString())
            .contentType(MediaType.APPLICATION_JSON)
            .content(body));
  }

  private String interaccionTutor(UUID learner, int n) {
    return "{\"attempt_id\":\""
        + UUID.randomUUID()
        + "\",\"challenge_id\":\""
        + UUID.randomUUID()
        + "\",\"course_cohort_id\":\""
        + cohort
        + "\",\"learner_id\":\""
        + learner
        + "\",\"message\":\"¿Cómo sigo con el paso "
        + n
        + "?\",\"risk_level\":\"low\"}";
  }

  /** Identidad M2M de practice-service; un usuario delegado por llamada evita el anti-flood. */
  private static MockHttpServletRequestBuilder practiceAs(
      UUID delegatedUser, MockHttpServletRequestBuilder request) {
    return request
        .header("X-Principal-Type", "service")
        .header("X-Service-Id", "practice-service")
        .header("X-Service-Scopes", "llm.tutor.interact llm.rag.query")
        .header("X-Delegated-User", delegatedUser.toString())
        .contentType(MediaType.APPLICATION_JSON);
  }

  /** Material indexado en la cohorte: sin fuentes el agente se abstiene y no llega al proveedor. */
  private void indexarMaterial(UUID cohortId) throws Exception {
    CURSOS_DEL_DOCENTE.clear();
    CURSOS_DEL_DOCENTE.add(cohortId);
    mvc.perform(
            practiceAs(TEACHER, post("/api/llm/rag/documents/sample"))
                .header("X-User-Roles", "TEACHER")
                .header("X-Teacher-Course-Ids", cohortId.toString())
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .param("course_cohort_id", cohortId.toString()))
        .andExpect(status().isCreated());
  }

  private int llamadasAgente() {
    return budget.snapshot(ModelFunction.AGENT).calls();
  }

  private static long segundosHastaMedianocheUtc(Clock reloj) {
    Instant ahora = reloj.instant();
    Instant medianoche =
        LocalDate.ofInstant(ahora, ZoneOffset.UTC).plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant();
    return Duration.between(ahora, medianoche).toSeconds();
  }
}
