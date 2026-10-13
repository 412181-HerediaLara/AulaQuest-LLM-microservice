package ar.edu.utn.frc.tup.piv.llm.e2e;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.application.worker.CalibrationRunWorker;
import ar.edu.utn.frc.tup.piv.llm.application.worker.PendingEvaluationWorker;
import ar.edu.utn.frc.tup.piv.llm.application.worker.RecalibrationScheduler;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.containers.KafkaContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

/**
 * Regresión del bug de case-sensitivity de headers M2M (rúbricas/golden-set/tutor devolvían 401
 * reales aunque el request viniera perfecto): a diferencia de {@link CalibrationFlowE2ETest}, acá
 * NO se usa {@code MockMvc} — {@code MockMvc} nunca pasa por el parser HTTP/1.1 real de Tomcat, que
 * expone los nombres de header en minúscula y es lo que originaba el bug. Usa {@link
 * TestRestTemplate} contra el puerto real ({@link LocalServerPort}) para reproducirlo de verdad.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
class GatewayIdentityRealHttpIT {

  @Container @ServiceConnection
  static PostgreSQLContainer<?> postgres =
      new PostgreSQLContainer<>(
          DockerImageName.parse("pgvector/pgvector:pg16").asCompatibleSubstituteFor("postgres"));

  @Container @ServiceConnection
  static KafkaContainer kafka =
      new KafkaContainer(DockerImageName.parse("confluentinc/cp-kafka:7.6.1"));

  @LocalServerPort private int port;

  @Autowired private TestRestTemplate restTemplate;

  @MockitoBean private CourseMembershipPort courseMembershipPort;

  @MockitoBean private CalibrationRunWorker calibrationRunWorker;

  @MockitoBean private PendingEvaluationWorker pendingEvaluationWorker;

  @MockitoBean private RecalibrationScheduler recalibrationScheduler;

  @Test
  void wellFormedM2mHeadersAreAcceptedOverRealHttp() {
    UUID courseId = UUID.randomUUID();
    UUID teacherId = UUID.randomUUID();
    when(courseMembershipPort.membership(any(), any(), any()))
        .thenReturn(new CourseMembershipPort.Membership("TEACHER", "ACTIVE"));

    HttpHeaders headers = new HttpHeaders();
    headers.set("X-Principal-Type", "service");
    headers.set("X-Service-Id", "backoffice-service");
    headers.set("X-Service-Scopes", "llm.golden-set.manage");
    headers.set("X-Delegated-User", teacherId.toString());
    headers.setContentType(org.springframework.http.MediaType.APPLICATION_JSON);

    var response =
        restTemplate.exchange(
            "http://localhost:" + port + "/api/llm/courses/" + courseId + "/golden-sets",
            HttpMethod.POST,
            new HttpEntity<>("{\"name\":\"IT Golden Set\"}", headers),
            String.class);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
  }

  @Test
  void anUntrustedServiceIsStillRejectedOverRealHttp() {
    UUID courseId = UUID.randomUUID();
    HttpHeaders headers = new HttpHeaders();
    headers.set("X-Principal-Type", "service");
    headers.set("X-Service-Id", "not-admin-service");
    headers.set("X-Service-Scopes", "llm.golden-set.manage");
    headers.set("X-Delegated-User", UUID.randomUUID().toString());
    headers.setContentType(org.springframework.http.MediaType.APPLICATION_JSON);

    var response =
        restTemplate.exchange(
            "http://localhost:" + port + "/api/llm/courses/" + courseId + "/golden-sets",
            HttpMethod.POST,
            new HttpEntity<>("{\"name\":\"IT Golden Set\"}", headers),
            String.class);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
  }

  private HttpStatus callAs(
      String service, String scope, String delegated, HttpMethod method, String path, String body) {
    HttpHeaders headers = new HttpHeaders();
    headers.set("X-Principal-Type", "service");
    headers.set("X-Service-Id", service);
    headers.set("X-Service-Scopes", scope);
    if (delegated != null) {
      headers.set("X-Delegated-User", delegated);
    }
    headers.setContentType(org.springframework.http.MediaType.APPLICATION_JSON);
    return HttpStatus.valueOf(
        restTemplate
            .exchange(
                "http://localhost:" + port + path, method, new HttpEntity<>(body, headers), String.class)
            .getStatusCode()
            .value());
  }

  @Test
  void backOfficeIsAcceptedAsDelegatedAdminOnlyInTheTwoDelegatedGroups() {
    String teacher = UUID.randomUUID().toString();
    String profile = "/api/llm/admin/institutional-calibration/profile";
    String assignment = "/api/llm/model-assignments/EVALUATOR";
    String institutional = "llm.institutional-calibration.manage";
    String assignments = "llm.model-assignment.manage";

    assertThat(callAs("backoffice-service", institutional, teacher, HttpMethod.GET, profile, null))
        .isNotIn(HttpStatus.UNAUTHORIZED, HttpStatus.FORBIDDEN);
    assertThat(callAs("backoffice-service", assignments, teacher, HttpMethod.GET, assignment, null))
        .isNotIn(HttpStatus.UNAUTHORIZED, HttpStatus.FORBIDDEN);

    assertThat(callAs("courses-service", institutional, teacher, HttpMethod.GET, profile, null))
        .isIn(HttpStatus.UNAUTHORIZED, HttpStatus.FORBIDDEN);
    assertThat(callAs("backoffice-service", institutional, null, HttpMethod.GET, profile, null))
        .isEqualTo(HttpStatus.FORBIDDEN);
    assertThat(callAs("backoffice-service", institutional, "no-uuid", HttpMethod.GET, profile, null))
        .isEqualTo(HttpStatus.FORBIDDEN);
    assertThat(callAs("backoffice-service", "otro.scope", teacher, HttpMethod.GET, profile, null))
        .isEqualTo(HttpStatus.UNAUTHORIZED);

    assertThat(
            callAs(
                "backoffice-service",
                "llm.golden-set.manage",
                teacher,
                HttpMethod.GET,
                "/api/llm/admin/rag/benchmark/runs/" + UUID.randomUUID(),
                null))
        .isEqualTo(HttpStatus.FORBIDDEN);
  }
}
