package ar.edu.utn.frc.tup.piv.llm.adapter.out.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseMembershipPort.Membership;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.ParameterizedTest;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.RestClient;

/**
 * El cliente contra un servidor HTTP real con las respuestas que courses-service publica
 * (`tpi-course` develop, operación getCourseCohortMembership), en vez de mocks del cliente.
 */
class GatewayCoursesMembershipClientHttpTest {

  private static final UUID COHORT = UUID.randomUUID();
  private static final UUID USER = UUID.randomUUID();
  private static final CallerIdentity CALLER = new CallerIdentity("svc", USER, "req-1", null);

  private HttpServer server;
  private GatewayCoursesMembershipClient client;
  private final AtomicReference<String> requestLine = new AtomicReference<>();
  private final AtomicReference<String> authorization = new AtomicReference<>();
  private volatile int status;
  private volatile String body;

  @BeforeEach
  void startServer() throws IOException {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/",
        exchange -> {
          requestLine.set(exchange.getRequestURI().toString());
          authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
          byte[] payload = body == null ? new byte[0] : body.getBytes(StandardCharsets.UTF_8);
          exchange.getResponseHeaders().add("Content-Type", "application/json");
          exchange.sendResponseHeaders(status, payload.length == 0 ? -1 : payload.length);
          if (payload.length > 0) {
            exchange.getResponseBody().write(payload);
          }
          exchange.close();
        });
    server.start();
    client =
        new GatewayCoursesMembershipClient(
            RestClient.builder(),
            "http://127.0.0.1:" + server.getAddress().getPort(),
            new OrganizationServiceToken((audience, scopes, onBehalfOf, organizationId) -> "service-token"),
            CourseCallOrganization.fixed(UUID.fromString("a0000000-0000-4000-8000-000000000001")));
  }

  @AfterEach
  void stopServer() {
    server.stop(0);
  }

  private void respond(int httpStatus, String json) {
    this.status = httpStatus;
    this.body = json;
  }

  private static String membership(String role, boolean canWrite) {
    String roleJson = role == null ? "null" : "\"" + role + "\"";
    return "{\"course_cohort_id\":\"" + COHORT + "\",\"cohort_status\":\"ACTIVE\",\"role\":"
        + roleJson + ",\"can_read\":" + (role != null) + ",\"can_write\":" + canWrite + "}";
  }

  @Test
  void callsTheRealEndpointWithTheServiceTokenAndTheUserAsAQueryParameter() {
    respond(200, membership("PROFESSOR", true));

    client.membership(COHORT, USER, CALLER);

    assertThat(requestLine.get())
        .isEqualTo("/api/course/course-cohorts/" + COHORT + "/membership?user_id=" + USER
            + "&organization_id=a0000000-0000-4000-8000-000000000001");
    assertThat(authorization.get()).isEqualTo("Bearer service-token");
  }

  @Test
  void anActiveProfessorMayOperateTheGenerator() {
    respond(200, membership("PROFESSOR", true));

    Membership result = client.membership(COHORT, USER, CALLER);

    assertThat(result.role()).isEqualTo("PROFESSOR");
    assertThat(result.status()).isEqualTo("ACTIVE");
    assertThat(result.canRead()).isTrue();
    assertThat(result.canWrite()).isTrue();
    assertThat(result.canMutate()).isTrue();
    assertThat(result.isActiveGenerationTeacher()).isTrue();
  }

  @Test
  void aReadOnlyProfessorMayNot() {
    respond(200, membership("PROFESSOR_READ_ONLY", false));

    Membership result = client.membership(COHORT, USER, CALLER);

    assertThat(result.role()).isEqualTo("PROFESSOR_READ_ONLY");
    assertThat(result.isActiveGenerationTeacher()).isFalse();
  }

  @Test
  void aManagerAndAStudentMayNot() {
    respond(200, membership("GESTOR", true));
    assertThat(client.membership(COHORT, USER, CALLER).isActiveGenerationTeacher()).isFalse();

    respond(200, membership("STUDENT", false));
    assertThat(client.membership(COHORT, USER, CALLER).isActiveGenerationTeacher()).isFalse();
  }

  @Test
  void aUserOutsideTheCohortAnswers200WithoutRoleAndIsNotATeacher() {
    respond(200, membership(null, false));

    Membership result = client.membership(COHORT, USER, CALLER);

    assertThat(result.role()).isNull();
    assertThat(result.isActiveGenerationTeacher()).isFalse();
    assertThat(result.isActiveCourseTeacher()).isFalse();
  }

  @Test
  void aMissingCohortIsForbidden() {
    respond(404, "{\"error\":\"cohort_not_found\"}");

    assertThatThrownBy(() -> client.membership(COHORT, USER, CALLER))
        .isInstanceOfSatisfying(
            CodedException.class,
            e -> {
              assertThat(LlmErrorCode.statusOf(e)).isEqualTo(HttpStatus.FORBIDDEN);
              assertThat(e.code()).isEqualTo("FORBIDDEN");
              assertThat(e.params()).containsEntry("courseId", COHORT.toString());
              assertThat(e.params()).containsEntry("httpStatus", 404);
            });
  }

  @ParameterizedTest
  @ValueSource(ints = {408, 429})
  void aTransientRejectionFromCoursesIsUnavailableNotForbidden(int status) {
    respond(status, "{\"error\":\"retry\"}");

    assertThatThrownBy(() -> client.membership(COHORT, USER, CALLER))
        .isInstanceOfSatisfying(
            CodedException.class,
            e -> {
              assertThat(LlmErrorCode.statusOf(e)).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
              assertThat(e.code()).isEqualTo("SERVICE_UNAVAILABLE");
              assertThat(e.params()).containsEntry("dependency", "courses");
            });
  }

  @Test
  void coursesRejectingTheServiceIsAnUnavailableServiceNotAForbiddenTeacher() {
    respond(403, "{\"error\":\"forbidden\"}");

    assertThatThrownBy(() -> client.membership(COHORT, USER, CALLER))
        .isInstanceOfSatisfying(
            CodedException.class,
            e -> {
              assertThat(LlmErrorCode.statusOf(e)).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
              assertThat(e.code()).isEqualTo("BAD_GATEWAY");
              assertThat(e.params()).containsEntry("dependency", "courses");
            });
  }

  @Test
  void statesTheOrganizationAsAComparisonBesidesTheOrganizationBoundToken() {
    UUID organization = UUID.fromString("a0000000-0000-4000-8000-000000000001");
    GatewayCoursesMembershipClient scoped =
        new GatewayCoursesMembershipClient(
            RestClient.builder(),
            "http://127.0.0.1:" + server.getAddress().getPort(),
            new OrganizationServiceToken((audience, scopes, onBehalfOf, organizationId) -> "service-token"),
            CourseCallOrganization.fixed(organization));
    respond(200, membership("PROFESSOR", true));

    scoped.membership(COHORT, USER, CALLER);

    assertThat(requestLine.get())
        .isEqualTo("/api/course/course-cohorts/" + COHORT + "/membership?user_id=" + USER
            + "&organization_id=" + organization);
  }
}
