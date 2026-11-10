package ar.edu.utn.frc.tup.piv.llm.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseAiModePort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.context.ImportTestcontainers;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * LLM-S18-H01 #4051 sobre HTTP real: tras mencionar al agente, los contadores de menciones por
 * resultado y por curso aparecen en {@code /actuator/prometheus} (puerto de management aparte,
 * como en despliegue), sin etiqueta de hilo ni de alumno.
 */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "management.server.port=0",
      "management.prometheus.metrics.export.enabled=true",
      // Cuenta la abstención sin material, que existe con el modo conversacional apagado.
      "llm.agent.conversational.enabled=false"
    })
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
@ImportTestcontainers(E2eContainers.class)
@DisplayName("LLM-S18-H01 #4051 — Métricas de menciones en /actuator/prometheus")
class AgentMentionMetricsIT {

  @LocalServerPort private int port;
  @LocalManagementPort private int managementPort;
  @Autowired private TestRestTemplate restTemplate;
  @Autowired private org.springframework.jdbc.core.JdbcTemplate jdbc;
  @MockitoBean private CourseAiModePort modes;

  /** Courses no está levantado: por defecto el curso tiene IA, como antes de la guarda. */
  @BeforeEach
  void courseWithAi() {
    lenient().when(modes.modeOf(any())).thenReturn(CourseAiMode.AI_ENABLED);
  }

  private HttpStatus mention(String cohortId, String senderRole) {
    jdbc.update(
        "insert into llm.course_organizations (course_id, organization_id) values (?, ?)"
            + " on conflict (course_id) do nothing",
        UUID.fromString(cohortId),
        ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID);
    HttpHeaders headers = new HttpHeaders();
    headers.setContentType(MediaType.APPLICATION_JSON);
    headers.set("X-Principal-Type", "service");
    headers.set("X-Service-Id", "chat-service");
    headers.set("X-Service-Scopes", "llm.agent.mention");
    headers.set("X-Request-Id", UUID.randomUUID().toString());
    Map<String, String> body =
        Map.of(
            "message_id", "msg-" + UUID.randomUUID(),
            "cohort_id", cohortId,
            "thread_id", "thread-" + UUID.randomUUID(),
            "sender_role", senderRole,
            "student_id", "alumno-" + UUID.randomUUID(),
            "text", "@agente ¿qué es un puntero?");
    return HttpStatus.valueOf(
        restTemplate
            .postForEntity(
                "http://localhost:" + port + "/api/llm/v1/agent/mentions",
                new HttpEntity<>(body, headers),
                String.class)
            .getStatusCode()
            .value());
  }

  @Test
  @DisplayName("Una abstención y un descarte por rol quedan contados por curso y resultado")
  void mentionCountersAreScraped() {
    String cohort = UUID.randomUUID().toString();

    assertThat(mention(cohort, "student")).isEqualTo(HttpStatus.OK);
    assertThat(mention(cohort, "bot")).isEqualTo(HttpStatus.NO_CONTENT);

    String scrape =
        restTemplate.getForObject(
            "http://localhost:" + managementPort + "/actuator/prometheus", String.class);

    assertThat(scrape)
        .contains("llm_agent_mentions_received_total{course_cohort_id=\"" + cohort + "\"} 2.0")
        .contains(
            "llm_agent_mentions_total{course_cohort_id=\"" + cohort + "\",outcome=\"abstained\"} 1.0")
        .contains(
            "llm_agent_mentions_total{course_cohort_id=\"" + cohort
                + "\",outcome=\"dropped_role\"} 1.0")
        .doesNotContain("thread_id")
        .doesNotContain("student_id");
  }
}
