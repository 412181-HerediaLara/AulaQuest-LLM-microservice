package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.PgVectorSchema;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagCapabilityPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.RagHealthIndicator;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.actuate.health.HealthEndpoint;
import org.springframework.boot.actuate.health.Status;
import org.springframework.boot.jdbc.DataSourceBuilder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * La app completa sobre {@code postgres:16-alpine}, la plantilla de DB del mesh, que no trae
 * pgvector: migra, arranca con health UP y RAG degradado de forma explícita (503 en ingesta y chat,
 * abstención en la mención al agente); el tutor sigue funcionando.
 */
@Import(RagWithoutPgvectorIT.AlpineDataSource.class)
class RagWithoutPgvectorIT extends AbstractIntegrationIT {

  static final PostgreSQLContainer<?> ALPINE =
      new PostgreSQLContainer<>(
          DockerImageName.parse("postgres:16-alpine").asCompatibleSubstituteFor("postgres"));

  static {
    ALPINE.start();
  }

  /**
   * Datasource propio contra la base sin la extensión. Un {@code @DynamicPropertySource} acá no
   * alcanza: el de {@link AbstractIntegrationIT} se impone. Con un bean {@link DataSource} propio,
   * Spring Boot descarta el autoconfigurado y Flyway migra esta base.
   */
  @TestConfiguration
  static class AlpineDataSource {
    @Bean
    DataSource dataSource() {
      return DataSourceBuilder.create()
          .url(ALPINE.getJdbcUrl())
          .username(ALPINE.getUsername())
          .password(ALPINE.getPassword())
          .build();
    }
  }

  @Autowired RagCapabilityPort rag;
  @Autowired HealthEndpoint health;
  @Autowired RagHealthIndicator ragHealth;

  @Test
  @DisplayName(
      "Dado PostgreSQL sin pgvector, cuando arranca el servicio, entonces migra la cadena completa"
          + " con V28 sin la parte vectorial y el health queda UP con RAG deshabilitado")
  void startsHealthyWithRagDisabled() {
    assertThat(jdbc.queryForObject("select current_setting('server_version')", String.class))
        .startsWith("16");
    assertThat(
            jdbc.queryForObject(
                "select description from llm.flyway_schema_history where version = '28'",
                String.class))
        .isEqualTo(PgVectorSchema.V28_WITHOUT_PGVECTOR_DESCRIPTION);
    assertThat(
            jdbc.queryForObject(
                "select count(*) from llm.flyway_schema_history where not success", Integer.class))
        .isZero();

    assertThat(rag.enabled()).isFalse();
    assertThat(rag.mode()).isEqualTo(RagCapabilityPort.Mode.AUTO);
    assertThat(rag.reason()).contains("pgvector");
    assertThat(health.health().getStatus()).isEqualTo(Status.UP);
    var ragStatus = ragHealth.health();
    assertThat(ragStatus.getStatus()).isEqualTo(Status.UP);
    assertThat(ragStatus.getDetails())
        .containsEntry("enabled", false)
        .containsEntry("mode", "auto")
        .containsKey("reason");
    assertThat(health.healthForPath("rag").getStatus()).isEqualTo(Status.UP);
  }

  @Test
  @DisplayName(
      "Dado RAG deshabilitado, cuando un docente pide el chat RAG o sube material, entonces recibe"
          + " 503 problem+json rag_unavailable y no se guarda ningún documento")
  void ragEndpointsAnswerServiceUnavailable() throws Exception {
    UUID cohort = UUID.randomUUID();

    MockHttpServletResponse chat =
        mvc.perform(
                practice(post("/api/llm/rag/chat"))
                    .header("Idempotency-Key", UUID.randomUUID().toString())
                    .content(
                        "{\"courseCohortId\":\""
                            + cohort
                            + "\",\"learnerId\":\""
                            + UUID.randomUUID()
                            + "\",\"documentIds\":[\""
                            + UUID.randomUUID()
                            + "\"],\"pregunta\":\"¿De qué trata el documento?\"}"))
            .andExpect(status().isServiceUnavailable())
            .andReturn()
            .getResponse();
    assertRagUnavailable(chat);

    MockHttpServletResponse sample =
        mvc.perform(
                practice(post("/api/llm/rag/documents/sample"))
                    .header("Idempotency-Key", UUID.randomUUID().toString())
                    .param("courseCohortId", cohort.toString()))
            .andExpect(status().isServiceUnavailable())
            .andReturn()
            .getResponse();
    assertRagUnavailable(sample);

    assertThat(jdbc.queryForObject("select count(*) from llm.rag_documents", Integer.class))
        .isZero();
  }

  @Test
  @DisplayName(
      "Dado RAG deshabilitado, cuando un docente lista el material de su curso, entonces responde"
          + " 200 con la lista vacía")
  void listingDocumentsStillWorks() throws Exception {
    UUID cohort = UUID.randomUUID();
    CURSOS_DEL_DOCENTE.clear();
    CURSOS_DEL_DOCENTE.add(cohort);

    var documents =
        body(
            mvc.perform(
                    practice(get("/api/llm/rag/documents"))
                        .header("X-User-Roles", "TEACHER")
                        .param("courseCohortId", cohort.toString()))
                .andExpect(status().isOk()));
    assertThat(documents.isArray()).isTrue();
    assertThat(documents.size()).isZero();
  }

  @Test
  @DisplayName(
      "Dado RAG deshabilitado, cuando un alumno menciona al agente, entonces responde 200 con la"
          + " abstención explícita sin fuentes y sin invocar al modelo")
  void agentMentionFallsBackToAbstention() throws Exception {
    String mention =
        json.writeValueAsString(
            Map.of(
                "messageId", "msg-" + UUID.randomUUID(),
                "cohortId", UUID.randomUUID().toString(),
                "threadId", "thread-" + UUID.randomUUID(),
                "senderRole", "student",
                "studentId", "alumno-" + UUID.randomUUID(),
                "text", "@agente ¿qué es un puntero?"));

    var reply =
        body(
            mvc.perform(
                    post("/api/llm/v1/agent/mentions")
                        .header("X-Principal-Type", "service")
                        .header("X-Service-Id", "chat-service")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mention))
                .andExpect(status().isOk()));
    assertThat(reply.path("status").asText()).isEqualTo("BLOCKED_NO_SOURCE");
    assertThat(reply.path("citations").size()).isZero();
  }

  @Test
  @DisplayName(
      "Dado RAG deshabilitado, cuando un alumno le escribe al tutor, entonces el tutor responde"
          + " normalmente")
  void tutorIsUnaffected() throws Exception {
    var answer =
        body(
            mvc.perform(
                    practice(post("/api/llm/tutor/interactions"))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .content(
                            "{\"attemptId\":\""
                                + UUID.randomUUID()
                                + "\",\"challengeId\":\""
                                + UUID.randomUUID()
                                + "\",\"courseCohortId\":\""
                                + UUID.randomUUID()
                                + "\",\"learnerId\":\""
                                + UUID.randomUUID()
                                + "\",\"message\":\"¿Cómo empiezo?\",\"riskLevel\":\"low\"}"))
                .andExpect(status().isOk()));
    assertThat(answer.path("state").asText()).isEqualTo("completed");
  }

  private void assertRagUnavailable(MockHttpServletResponse response) throws Exception {
    assertThat(response.getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
    var problem = json.readTree(response.getContentAsString());
    assertThat(problem.path("status").asInt()).isEqualTo(503);
    assertThat(problem.path("error").asText()).isEqualTo("rag_unavailable");
    assertThat(problem.path("title").asText()).isEqualTo("RAG no disponible");
    assertThat(problem.path("detail").asText()).contains("pgvector");
  }

  /** Identidad M2M de practice-service delegando en un usuario nuevo (evita el anti-flood). */
  private static MockHttpServletRequestBuilder practice(MockHttpServletRequestBuilder request) {
    return request
        .header("X-Principal-Type", "service")
        .header("X-Service-Id", "practice-service")
        .header("X-Service-Scopes", "llm.tutor.interact llm.rag.query")
        .header("X-Delegated-User", TEACHER.toString())
        .contentType(MediaType.APPLICATION_JSON);
  }
}
