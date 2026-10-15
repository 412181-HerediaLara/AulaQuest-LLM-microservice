package ar.edu.utn.frc.tup.piv.llm.e2e;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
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
        .thenReturn(new CourseMembershipPort.Membership("TEACHER", "ACTIVE", true, true));

    HttpHeaders headers = new HttpHeaders();
    headers.set("X-Principal-Type", "user");
    headers.set("X-User-Id", teacherId.toString());
    headers.set("X-User-Roles", "PROFESSOR");
    headers.setContentType(org.springframework.http.MediaType.APPLICATION_JSON);

    var response =
        restTemplate.exchange(
            "http://localhost:" + port + "/api/llm/courses/" + courseId + "/golden-sets",
            HttpMethod.POST,
            new HttpEntity<>("{\"name\":\"IT Golden Set\"}", headers),
            String.class);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
  }

  /**
   * Un {@code X-Delegated-User} forjado no cambia nada: la misma petición de usuario humano da la
   * misma respuesta con o sin él, y la identidad resuelta sigue siendo la de {@code X-User-Id}.
   */
  @Test
  void forgedDelegatedUserHeaderBehavesLikeAbsentOne() {
    UUID courseId = UUID.randomUUID();
    UUID teacherId = UUID.randomUUID();
    when(courseMembershipPort.membership(any(), any(), any()))
        .thenReturn(new CourseMembershipPort.Membership("TEACHER", "ACTIVE", true, true));
    String url = "http://localhost:" + port + "/api/llm/courses/" + courseId + "/golden-sets";

    HttpHeaders sinForjado = humanHeaders(teacherId);
    HttpHeaders conForjado = humanHeaders(teacherId);
    conForjado.set("X-Delegated-User", UUID.randomUUID().toString());

    var sin =
        restTemplate.exchange(
            url, HttpMethod.POST, new HttpEntity<>("{\"name\":\"IT Golden Set sin\"}", sinForjado), String.class);
    var con =
        restTemplate.exchange(
            url, HttpMethod.POST, new HttpEntity<>("{\"name\":\"IT Golden Set con\"}", conForjado), String.class);

    assertThat(con.getStatusCode()).isEqualTo(sin.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    verify(courseMembershipPort, times(2)).membership(any(), eq(teacherId), any());
  }

  private static HttpHeaders humanHeaders(UUID userId) {
    HttpHeaders headers = new HttpHeaders();
    headers.set("X-Principal-Type", "user");
    headers.set("X-User-Id", userId.toString());
    headers.set("X-User-Roles", "PROFESSOR");
    headers.setContentType(org.springframework.http.MediaType.APPLICATION_JSON);
    return headers;
  }

  /**
   * Un servicio no confiable sigue rechazado aunque llegue un {@code X-Delegated-User} forjado: ese
   * header ya no existe en producción y el filtro lo ignora; el rechazo depende solo de
   * {@code X-Service-Id}.
   */
  @Test
  void anUntrustedServiceIsStillRejectedOverRealHttp() {
    UUID courseId = UUID.randomUUID();
    HttpHeaders headers = new HttpHeaders();
    headers.set("X-Principal-Type", "service");
    headers.set("X-Service-Id", "not-admin-service");
    headers.set("X-Service-Scopes", "llm.golden-set.manage");
    // Header forjado/obsoleto: debe ignorarse.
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
}
