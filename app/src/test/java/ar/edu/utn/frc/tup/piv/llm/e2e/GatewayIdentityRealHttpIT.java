package ar.edu.utn.frc.tup.piv.llm.e2e;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EconomicLedgerPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PhysicalAttemptPort;
import ar.edu.utn.frc.tup.piv.llm.application.worker.CalibrationRunWorker;
import ar.edu.utn.frc.tup.piv.llm.application.worker.PendingEvaluationWorker;
import ar.edu.utn.frc.tup.piv.llm.application.worker.RecalibrationScheduler;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.LogicalOperation;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.PhysicalEvidence;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.PriceSnapshot;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.TokenUsage;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.context.ImportTestcontainers;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Regresión del bug de case-sensitivity de headers M2M (rúbricas/golden-set/tutor devolvían 401
 * reales aunque el request viniera perfecto): a diferencia de {@link CalibrationFlowE2EIT}, acá
 * NO se usa {@code MockMvc} — {@code MockMvc} nunca pasa por el parser HTTP/1.1 real de Tomcat, que
 * expone los nombres de header en minúscula y es lo que originaba el bug. Usa {@link
 * TestRestTemplate} contra el puerto real ({@link LocalServerPort}) para reproducirlo de verdad.
 */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
      "llm.consumption.user-view-enabled=false",
      "app.security.trust-unsigned-bearer=false",
      "llm.workbench.enabled=false"
    })
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
@ImportTestcontainers(E2eContainers.class)
class GatewayIdentityRealHttpIT {

  @LocalServerPort private int port;

  @Autowired private TestRestTemplate restTemplate;

  @Autowired private PhysicalAttemptPort physical;

  @Autowired private JdbcTemplate jdbc;

  @Autowired private ObjectMapper json;

  @MockitoBean private CourseMembershipPort courseMembershipPort;

  @MockitoBean private CalibrationRunWorker calibrationRunWorker;

  @MockitoBean private PendingEvaluationWorker pendingEvaluationWorker;

  @MockitoBean private RecalibrationScheduler recalibrationScheduler;

  @Test
  void humanAdminReadsDurableFailoverAndQualityWithoutInventingCharges() throws Exception {
    UUID course = UUID.randomUUID();
    ownCourse(course);
    UUID user = UUID.randomUUID();
    String model = "quality-" + UUID.randomUUID();
    var operation = new PhysicalAttemptPort.Operation(UUID.randomUUID(), ModelFunction.TUTOR,
        new AiCallAttribution(AiCallDomain.TUTOR, course, user),
        new LogicalOperation.Trace(UUID.randomUUID().toString(),
            "00-12345678901234567890123456789012-1234567890123456-01"));
    var price = new PriceSnapshot(BigDecimal.ONE, new BigDecimal("2"), "synthetic-it", Instant.EPOCH);
    var usages = List.of(
        new TokenUsage(10, 0, TokenUsage.Quality.REPORTED),
        new TokenUsage(20, 10, TokenUsage.Quality.REPORTED),
        new TokenUsage(7, null, TokenUsage.Quality.REPORTED),
        new TokenUsage(5, 5, TokenUsage.Quality.ESTIMATED), TokenUsage.unknown());
    String[] scopes = {"GLOBAL", "COURSE", "USER", "GLOBAL", "USER"};
    for (int i = 0; i < usages.size(); i++) {
      var target = new EconomicLedgerPort.Target("fake", model, null,
          new EconomicLedgerPort.CredentialAttribution(UUID.randomUUID(), scopes[i]));
      var attempt = new EconomicLedgerPort.Attempt(UUID.randomUUID(), i + 1, target, price, true);
      var request = new PhysicalAttemptPort.Request(operation, attempt, Instant.now().plusSeconds(30));
      assertThat(physical.prepare(request)).isTrue();
      var evidence = new PhysicalEvidence(i == 0 ? PhysicalEvidence.Outcome.FAILED : PhysicalEvidence.Outcome.VALID,
          usages.get(i), 10);
      physical.record(attempt.id(), evidence);
      assertThat(physical.prepare(request)).isFalse();
      physical.record(attempt.id(), evidence);
    }
    String today = LocalDate.now(ZoneOffset.UTC).toString();
    var headers = humanHeaders(user);
    headers.set("X-User-Roles", "ADMIN");
    var response = restTemplate.exchange(consumptionUrl("domains/tutor?from=" + today + "&to=" + today),
        HttpMethod.GET, new HttpEntity<>(headers), String.class);
    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    var body = json.readTree(response.getBody());
    var result = StreamSupport.stream(body.get("models").spliterator(), false)
        .filter(item -> model.equals(item.get("model").asText())).findFirst().orElseThrow();
    assertThat(result.get("calls").asInt()).isEqualTo(5);
    assertThat(result.get("tokens_in").asInt()).isEqualTo(42);
    assertThat(result.get("tokens_out").asInt()).isEqualTo(15);
    assertThat(result.get("cost_usd").asText()).isEqualTo("0.0650");
    assertThat(result.get("errors").asInt()).isEqualTo(1);
    assertThat(jdbc.queryForObject("select count(*) from llm.ai_call_log where gateway_operation_id = ?"
        + " and cost_usd is null", Integer.class, operation.id())).isEqualTo(2);
    assertThat(jdbc.queryForObject("select count(distinct credential_scope) from llm.ai_call_log"
        + " where gateway_operation_id = ?", Integer.class, operation.id())).isEqualTo(3);
    assertThat(jdbc.queryForObject("select count(*) from llm.gateway_economic_operations where id = ?",
        Integer.class, operation.id())).isZero();
  }

  @ParameterizedTest
  @ValueSource(strings = {"summary", "providers", "domains", "domains/tutor", "timeseries?granularity=day", "credentials"})
  void consumptionAcceptsAdminIdentityOverRealHttp(String endpoint) {
    var headers = humanHeaders(UUID.randomUUID());
    headers.set("x-user-roles", "ADMIN");
    headers.set("x-request-id", UUID.randomUUID().toString());
    headers.set("traceparent", "00-12345678901234567890123456789012-1234567890123456-01");

    var response = restTemplate.exchange(
        consumptionUrl(endpoint), HttpMethod.GET, new HttpEntity<>(headers), String.class);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(response.getHeaders().getContentType()).isNotNull();
    assertThat(response.getBody()).doesNotContain("secret_ref", "apiKey", "prompt");
  }

  @ParameterizedTest
  @ValueSource(strings = {"STUDENT", "PROFESSOR"})
  void consumptionRejectsNonAdminsEvenWithForgedDelegation(String role) {
    var headers = humanHeaders(UUID.randomUUID());
    headers.set("X-User-Roles", role);
    headers.set("X-Delegated-User", UUID.randomUUID().toString());
    for (String endpoint : new String[] {"summary", "providers", "domains", "timeseries", "credentials", "users?role=STUDENT"}) {
      var response = restTemplate.exchange(
          consumptionUrl(endpoint), HttpMethod.GET, new HttpEntity<>(headers), String.class);
      assertThat(response.getStatusCode()).as(endpoint).isEqualTo(HttpStatus.FORBIDDEN);
      assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "Bearer not-a-jwt", "Bearer eyJhbGciOiJub25lIn0.eyJyb2xlcyI6WyJBRE1JTiJdfQ."})
  void bearerAloneCannotManufactureAdministrativeIdentity(String authorization) {
    var headers = new HttpHeaders();
    if (!authorization.isEmpty()) {
      headers.set("Authorization", authorization);
    }
    var response = restTemplate.exchange(
        consumptionUrl("summary"), HttpMethod.GET, new HttpEntity<>(headers), String.class);
    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
  }

  @Test
  void userReportRemainsHiddenWithTheProductionPrivacyDefault() {
    var headers = humanHeaders(UUID.randomUUID());
    headers.set("X-User-Roles", "ADMIN");
    var response = restTemplate.exchange(
        consumptionUrl("users?role=STUDENT"), HttpMethod.GET, new HttpEntity<>(headers), String.class);
    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
  }

  @Test
  void untrustedServiceCannotReadConsumptionEvenIfItClaimsAdmin() {
    var headers = new HttpHeaders();
    headers.set("X-Principal-Type", "service");
    headers.set("X-Service-Id", "not-admin-service");
    headers.set("X-Service-Scopes", "llm.golden-set.manage");
    headers.set("X-Delegated-User", UUID.randomUUID().toString());
    headers.set("X-User-Roles", "ADMIN");
    var response = restTemplate.exchange(
        consumptionUrl("summary"), HttpMethod.GET, new HttpEntity<>(headers), String.class);
    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
  }

  @Test
  void gatewayBufferRemainsServiceOnlyWithoutExtendingHumanConsumptionPermissions() {
    var human = humanHeaders(UUID.randomUUID());
    human.set("X-User-Roles", "ADMIN");
    var service = new HttpHeaders();
    service.set("X-Principal-Type", "service");
    service.set("X-Service-Id", "backoffice-service");
    service.set("X-Service-Scopes", "llm.golden-set.manage");
    service.set("X-Delegated-User", UUID.randomUUID().toString());
    for (String path : new String[] {"usage", "calls?limit=201", "calls?limit=0"}) {
      String url = "http://localhost:" + port + "/api/llm/admin/gateway/" + path;
      assertThat(restTemplate.exchange(url, HttpMethod.GET, new HttpEntity<>(human), String.class).getStatusCode())
          .as(path + " human").isEqualTo(HttpStatus.UNAUTHORIZED);
      assertThat(restTemplate.exchange(url, HttpMethod.GET, new HttpEntity<>(service), String.class).getStatusCode())
          .as(path + " service").isEqualTo(HttpStatus.OK);
    }
  }

  private String consumptionUrl(String endpoint) {
    return "http://localhost:" + port + "/api/llm/admin/consumption/" + endpoint;
  }

  @Test
  void wellFormedM2mHeadersAreAcceptedOverRealHttp() {
    UUID courseId = UUID.randomUUID();
    ownCourse(courseId);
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
    ownCourse(courseId);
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
    ownCourse(courseId);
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

  /**
   * Registra el curso como propio de la organización de test, como hace el evento de Cursos. Sin
   * dueño registrado el gate consulta a Cursos, que no está levantado en este test (responde 503).
   * @param courseId curso que el test usa
   */
  private void ownCourse(UUID courseId) {
    jdbc.update(
        "insert into llm.course_organizations (course_id, organization_id) values (?, ?)"
            + " on conflict (course_id) do nothing",
        courseId,
        ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID);
  }
}
