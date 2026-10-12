package ar.edu.utn.frc.tup.piv.llm.e2e;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.service.RagMaterialMetricContext;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagMetrics;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.ActiveProfiles;
import org.testcontainers.containers.KafkaContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

/**
 * Confirma sobre HTTP real, con {@code management.server.port} distinto del puerto de la app (como
 * en despliegue), que {@code /actuator/prometheus} sigue siendo {@code permitAll()} — el {@link
 * ar.edu.utn.frc.tup.piv.llm.configuration.SecurityConfig} principal sí cubre el contexto de
 * management. {@code management.prometheus.metrics.export.enabled} se fuerza porque
 * {@code @SpringBootTest} deshabilita la exportación de métricas por defecto; en despliegue real
 * está habilitada.
 */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "management.server.port=0",
      "management.prometheus.metrics.export.enabled=true"
    })
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
class ActuatorManagementPortIT {

  @Container @ServiceConnection
  static PostgreSQLContainer<?> postgres =
      new PostgreSQLContainer<>(
          DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"));

  @Container @ServiceConnection
  static KafkaContainer kafka =
      new KafkaContainer(DockerImageName.parse("confluentinc/cp-kafka:7.6.1"));

  @LocalManagementPort private int managementPort;

  @Autowired private TestRestTemplate restTemplate;
  @Autowired private RagMetrics metrics;

  @Test
  void prometheusScrapeOnSeparateManagementPortIsNotBlocked() {
    var response =
        restTemplate.getForEntity(
            "http://localhost:" + managementPort + "/actuator/prometheus", String.class);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(response.getBody()).contains("# HELP");
  }

  @Test
  void prometheusScrapeIncludesBoundedMaterialVersionDetail() {
    metrics.recordPagesExtracted(
        new RagMaterialMetricContext("material-http", 7), 1, "file", "text");
    metrics.recordIngestionObservation(3, 1, 1, 2, true);

    String scrape =
        restTemplate.getForObject(
            "http://localhost:" + managementPort + "/actuator/prometheus", String.class);

    assertThat(scrape)
        .contains("llm_rag_ingestion_material_pages_total")
        .contains("materialId=\"material-http\"")
        .contains("version=\"7\"")
        .contains("llm_rag_ingestion_observation_missing_results 1.0")
        .contains("llm_rag_ingestion_observation_outbox_delayed 2.0");
  }
}
