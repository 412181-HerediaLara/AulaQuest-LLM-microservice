package ar.edu.utn.frc.tup.piv.llm.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.containers.KafkaContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

/**
 * LLM-S18-H01 #4051 sobre HTTP real: tras mencionar al agente, los contadores de menciones por
 * resultado y por curso aparecen en {@code /actuator/prometheus} (puerto de management aparte,
 * como en despliegue), sin etiqueta de hilo ni de alumno.
 */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "management.server.port=0",
      "management.prometheus.metrics.export.enabled=true"
    })
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
@DisplayName("LLM-S18-H01 #4051 — Métricas de menciones en /actuator/prometheus")
class AgentMentionMetricsIT {

  @Container @ServiceConnection
  static PostgreSQLContainer<?> postgres =
      new PostgreSQLContainer<>(
          DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"));

  @Container @ServiceConnection
  static KafkaContainer kafka =
      new KafkaContainer(DockerImageName.parse("confluentinc/cp-kafka:7.6.1"));

  @LocalServerPort private int port;
  @LocalManagementPort private int managementPort;
  @Autowired private TestRestTemplate restTemplate;

  private HttpStatus mention(String cohortId, String senderRole) {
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
