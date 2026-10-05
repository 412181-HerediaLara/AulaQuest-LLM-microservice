package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.AgentMentionLogPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.QuotaRegistry;
import ar.edu.utn.frc.tup.piv.llm.application.worker.AgentMentionRetentionWorker;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * LLM-S18-H01 #4049 con Postgres real (V65): cada mención deja un registro con su resultado,
 * separado de las conversaciones del tutor, y la retención borra solo lo vencido.
 */
@DisplayName("LLM-S18-H01 #4049 — Registro de menciones y retención")
class AgentMentionLogIT extends AbstractIntegrationIT {

  private static final String MENTIONS = "/api/llm/v1/agent/mentions";

  @Autowired JdbcTemplate jdbc;
  @Autowired QuotaRegistry quotas;
  @Autowired AgentMentionLogPort mentionLog;

  @BeforeEach
  void limpiar() {
    quotas.resetAll();
  }

  private ResultActions mention(
      String messageId, UUID cohort, String thread, String role, String student, String text)
      throws Exception {
    String body =
        json.writeValueAsString(
            Map.of(
                "message_id", messageId,
                "cohort_id", cohort.toString(),
                "thread_id", thread,
                "sender_role", role,
                "student_id", student,
                "text", text));
    return mvc.perform(
        post(MENTIONS)
            .header("X-Principal-Type", "service")
            .header("X-Service-Id", "chat-service")
            .header("X-Service-Scopes", "llm.agent.mention")
            .header("X-Request-Id", "req-" + messageId)
            .header("traceparent", "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01")
            .contentType(MediaType.APPLICATION_JSON)
            .content(body));
  }

  private Map<String, Object> row(String messageId) {
    return jdbc.queryForMap(
        "select outcome, reply_text, citations::text as citations, request_id, traceparent,"
            + " course_cohort_id, thread_id, mention_text"
            + " from llm.agent_mentions where message_id = ?",
        messageId);
  }

  private void indexarMaterial(UUID cohortId) throws Exception {
    CURSOS_DEL_DOCENTE.clear();
    CURSOS_DEL_DOCENTE.add(cohortId);
    MockHttpServletRequestBuilder sample =
        post("/api/llm/rag/documents/sample")
            .header("X-Principal-Type", "service")
            .header("X-Service-Id", "practice-service")
            .header("X-Service-Scopes", "llm.tutor.interact llm.rag.query")
            .header("X-Delegated-User", TEACHER.toString())
            .header("X-User-Roles", "TEACHER")
            .header("X-Teacher-Course-Ids", cohortId.toString())
            .header("Idempotency-Key", UUID.randomUUID().toString())
            .param("course_cohort_id", cohortId.toString());
    mvc.perform(sample).andExpect(status().isCreated());
  }

  @Test
  @DisplayName("Respondida, abstenida, cortada por cuota y por bucle dejan su fila; por rol no (#6684)")
  void everyOutcomeLeavesARecord() throws Exception {
    UUID conMaterial = UUID.randomUUID();
    UUID sinMaterial = UUID.randomUUID();
    indexarMaterial(conMaterial);
    String id = UUID.randomUUID().toString();

    mention(id + "-ok", conMaterial, "th-ok-" + id, "student", "al-1", "@agente ¿de qué trata el documento?")
        .andExpect(status().isOk());
    mention(id + "-abs", sinMaterial, "th-abs-" + id, "student", "al-2", "@agente ¿qué es un puntero?")
        .andExpect(status().isOk());
    mention(id + "-bot", sinMaterial, "th-bot-" + id, "bot", "bot-1", "@agente hola")
        .andExpect(status().isNoContent());
    for (int i = 0; i < 20; i++) {
      quotas.consume(QuotaRegistry.FUNCTION_AGENT, "al-sin-cuota");
    }
    mention(id + "-quota", sinMaterial, "th-q-" + id, "student", "al-sin-cuota", "@agente pregunta")
        .andExpect(status().isTooManyRequests());
    for (int i = 0; i < 4; i++) {
      mention(id + "-loop-" + i, sinMaterial, "th-loop-" + id, "teacher", "prof-" + i, "@agente " + i);
    }

    Map<String, Object> answered = row(id + "-ok");
    assertThat(answered.get("outcome")).isEqualTo("answered");
    assertThat((String) answered.get("reply_text")).isNotBlank();
    assertThat((String) answered.get("citations")).contains("pageNumber");
    assertThat(answered.get("request_id")).isEqualTo("req-" + id + "-ok");
    assertThat((String) answered.get("traceparent")).startsWith("00-4bf92f3577b34da6");
    assertThat(answered.get("course_cohort_id")).isEqualTo(conMaterial);

    Map<String, Object> abstained = row(id + "-abs");
    assertThat(abstained.get("outcome")).isEqualTo("abstained");
    assertThat(abstained.get("reply_text")).isNull();
    assertThat(abstained.get("citations")).isEqualTo("[]");

    // #6684: dropped_role ya se cuenta en llm.agent.mentions; no ocupa la tabla.
    assertThat(count(id + "-bot")).isZero();
    assertThat(row(id + "-quota").get("outcome")).isEqualTo("quota_exceeded");
    assertThat(row(id + "-loop-3").get("outcome")).isEqualTo("loop_suspected");
  }

  @Test
  @DisplayName("#6684 — Un texto muy largo se guarda truncado al tope configurado")
  void aVeryLongMentionTextIsStoredTruncated() throws Exception {
    String messageId = "msg-long-" + UUID.randomUUID();
    String text = "@agente " + "x".repeat(5000);

    mention(messageId, UUID.randomUUID(), "th-long-" + messageId, "student", "al-long", text);

    String stored = (String) row(messageId).get("mention_text");
    assertThat(stored).hasSize(2000).isEqualTo(text.substring(0, 2000));
  }

  private int count(String messageId) {
    return jdbc.queryForObject(
        "select count(*) from llm.agent_mentions where message_id = ?", Integer.class, messageId);
  }

  @Test
  @DisplayName("Si el chat reintenta con el mismo message_id no se duplica el registro")
  void retryWithSameMessageIdDoesNotDuplicate() throws Exception {
    UUID cohort = UUID.randomUUID();
    String messageId = "msg-retry-" + UUID.randomUUID();

    mention(messageId, cohort, "th-r1-" + messageId, "student", "al-r", "@agente primera")
        .andExpect(status().isOk());
    // Otro studentId: RagQueryGuardrail tiene un cooldown de 1,2 s por alumno; acá se prueba la
    // idempotencia por message_id, no ese límite.
    mention(messageId, cohort, "th-r2-" + messageId, "student", "al-r2", "@agente reintento")
        .andExpect(status().isOk());

    assertThat(
            jdbc.queryForObject(
                "select count(*) from llm.agent_mentions where message_id = ?",
                Integer.class,
                messageId))
        .isEqualTo(1);
  }

  @Test
  @DisplayName("La retención borra las menciones de más de 30 días y deja las recientes")
  void retentionDeletesOnlyExpiredRows() {
    Instant now = Instant.parse("2026-10-04T12:00:00Z");
    UUID cohort = UUID.randomUUID();
    String vieja = "msg-old-" + UUID.randomUUID();
    String limite = "msg-edge-" + UUID.randomUUID();
    String reciente = "msg-new-" + UUID.randomUUID();
    for (String messageId : List.of(vieja, limite, reciente)) {
      mentionLog.record(
          new AgentMentionLogPort.Entry(
              new AgentMentionLogPort.Mention(messageId, cohort, "th", "student", null, "@agente"),
              "abstained", null, List.of(), null, null));
    }
    setCreatedAt(vieja, now.minusSeconds(31L * 24 * 3600));
    setCreatedAt(limite, now.minusSeconds(29L * 24 * 3600));
    setCreatedAt(reciente, now.minusSeconds(3600));

    AgentMentionRetentionWorker worker =
        new AgentMentionRetentionWorker(mentionLog, Clock.fixed(now, ZoneOffset.UTC), 30);
    int deleted = worker.purgeExpired();

    assertThat(deleted).isGreaterThanOrEqualTo(1);
    assertThat(exists(vieja)).isFalse();
    assertThat(exists(limite)).isTrue();
    assertThat(exists(reciente)).isTrue();
  }

  private void setCreatedAt(String messageId, Instant createdAt) {
    jdbc.update(
        "update llm.agent_mentions set created_at = ? where message_id = ?",
        OffsetDateTime.ofInstant(createdAt, ZoneOffset.UTC),
        messageId);
  }

  private boolean exists(String messageId) {
    return Boolean.TRUE.equals(
        jdbc.queryForObject(
            "select exists(select 1 from llm.agent_mentions where message_id = ?)",
            Boolean.class,
            messageId));
  }
}
