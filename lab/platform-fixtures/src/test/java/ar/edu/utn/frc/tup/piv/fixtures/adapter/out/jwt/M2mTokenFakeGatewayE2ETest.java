package ar.edu.utn.frc.tup.piv.fixtures.adapter.out.jwt;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import ar.edu.utn.frc.tup.piv.fakegateway.config.FakeGatewayProperties;
import ar.edu.utn.frc.tup.piv.fakegateway.error.GatewayException;
import ar.edu.utn.frc.tup.piv.fakegateway.identity.CredentialResolver;
import ar.edu.utn.frc.tup.piv.fakegateway.identity.Hs256Jwt;
import ar.edu.utn.frc.tup.piv.fakegateway.routing.ProxyController;
import ar.edu.utn.frc.tup.piv.fakegateway.routing.UpstreamProxy;
import ar.edu.utn.frc.tup.piv.fixtures.application.exception.ForbiddenRequestException;
import ar.edu.utn.frc.tup.piv.fixtures.application.model.M2mClient;
import ar.edu.utn.frc.tup.piv.fixtures.application.model.M2mTokenCommand;
import ar.edu.utn.frc.tup.piv.fixtures.application.service.M2mTokenService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * Emite tokens con platform-fixtures y los valida con el validador real de
 * fake-gateway (CredentialResolver + ProxyController, sin upstream real).
 */
class M2mTokenFakeGatewayE2ETest {

  private static final String SECRET = "lab-only-not-a-real-secret-0123456789";
  private static final String COURSE_PATH = "/api/course/course-cohorts/c1/membership";
  private static final String LLM_PATH = "/api/llm/v1/tutor/interactions";

  private final Clock clock = Clock.systemUTC();
  private final M2mTokenService issuer = new M2mTokenService(
      List.of(
          new M2mClient("llm-service", "fixture-llm-service-secret", "course-service", List.of("course.enrollment.read")),
          new M2mClient("chat-service", "fixture-chat-service-secret", "llm-service", List.of("moderation:decide"))),
      3600L,
      new Hs256M2mTokenSigner(SECRET, new ObjectMapper()),
      clock);
  private final UpstreamProxy upstream = mock(UpstreamProxy.class);
  private final ProxyController gateway = gateway(SECRET);

  @Test
  void tokenDeLlmServicePasaLaRutaDeCursos() throws Exception {
    String token = issue("llm-service", "fixture-llm-service-secret", "course.enrollment.read", "course-service");
    MockHttpServletRequest request = request(COURSE_PATH, token);
    MockHttpServletResponse response = new MockHttpServletResponse();

    assertThatCode(() -> gateway.proxy(request, response)).doesNotThrowAnyException();
    verify(upstream).forward(eq(request), eq(response), any(), any());
  }

  @Test
  void tokenDeChatServicePasaLaRutaDeLlm() throws Exception {
    String token = issue("chat-service", "fixture-chat-service-secret", "moderation:decide", "llm-service");
    MockHttpServletRequest request = request(LLM_PATH, token);

    assertThatCode(() -> gateway.proxy(request, new MockHttpServletResponse())).doesNotThrowAnyException();
  }

  @Test
  void audienciaInvalidaEnLaRutaDeCursosDa403() throws Exception {
    String token = issue("chat-service", "fixture-chat-service-secret", "moderation:decide", "llm-service");

    assertStatus(() -> gateway.proxy(request(COURSE_PATH, token), new MockHttpServletResponse()), HttpStatus.FORBIDDEN);
  }

  @Test
  void audienciaInvalidaEnLaRutaDeLlmDa403() throws Exception {
    String token = issue("llm-service", "fixture-llm-service-secret", "course.enrollment.read", "course-service");

    assertStatus(() -> gateway.proxy(request(LLM_PATH, token), new MockHttpServletResponse()), HttpStatus.FORBIDDEN);
  }

  @Test
  void scopeInvalidoEnTokenFirmadoConEseScopeDa403() {
    String token = new Hs256M2mTokenSigner(SECRET, new ObjectMapper()).sign(Map.of(
        "sub", "llm-service",
        "aud", List.of("course-service"),
        "scope", "moderation:decide",
        "token_use", "service",
        "iat", clock.instant().getEpochSecond(),
        "exp", clock.instant().getEpochSecond() + 600));

    assertStatus(() -> gateway.proxy(request(COURSE_PATH, token), new MockHttpServletResponse()), HttpStatus.FORBIDDEN);
  }

  @Test
  void tokenFirmadoConOtroSecretoDa401() throws Exception {
    String token = new Hs256M2mTokenSigner("otro-secreto-de-laboratorio-0123456789", new ObjectMapper()).sign(Map.of(
        "sub", "llm-service",
        "aud", List.of("course-service"),
        "scope", "course.enrollment.read",
        "token_use", "service",
        "iat", clock.instant().getEpochSecond(),
        "exp", clock.instant().getEpochSecond() + 600));

    assertStatus(() -> gateway.proxy(request(COURSE_PATH, token), new MockHttpServletResponse()), HttpStatus.UNAUTHORIZED);
  }

  @Test
  void clienteOScopeNoAutorizadoNoRecibeTokenDelEmisor() {
    assertThatThrownBy(() -> issuer.issue(new M2mTokenCommand(
        "llm-service", "fixture-llm-service-secret", "client_credentials", "llm.golden-set.manage", "course-service")))
        .isInstanceOf(ForbiddenRequestException.class);
    assertThatThrownBy(() -> issuer.issue(new M2mTokenCommand(
        "llm-service", "fixture-llm-service-secret", "client_credentials", "course.enrollment.read", "llm-service")))
        .isInstanceOf(ForbiddenRequestException.class);
  }

  private String issue(String clientId, String secret, String scope, String audience) {
    return issuer.issue(new M2mTokenCommand(clientId, secret, "client_credentials", scope, audience)).accessToken();
  }

  private static MockHttpServletRequest request(String path, String token) {
    MockHttpServletRequest request = new MockHttpServletRequest("GET", path);
    request.addHeader("Authorization", "Bearer " + token);
    return request;
  }

  private static void assertStatus(ThrowingRunnable call, HttpStatus expected) {
    assertThatThrownBy(call::run)
        .isInstanceOfSatisfying(GatewayException.class, ex -> org.assertj.core.api.Assertions.assertThat(ex.getStatus()).isEqualTo(expected));
  }

  private ProxyController gateway(String secret) {
    FakeGatewayProperties properties = new FakeGatewayProperties(
        secret,
        3600,
        Duration.ofSeconds(10),
        List.of(
            new FakeGatewayProperties.Route("course", "/api/course/**", "http://upstream", FakeGatewayProperties.Access.PRIVATE,
                "course-service", "course.enrollment.read"),
            new FakeGatewayProperties.Route("llm", "/api/llm/**", "http://upstream", FakeGatewayProperties.Access.PRIVATE,
                "llm-service", null)));
    CredentialResolver resolver = new CredentialResolver(new Hs256Jwt(secret, clock));
    return new ProxyController(properties, resolver, upstream);
  }

  /** Operación que puede lanzar una excepción de E/S. */
  @FunctionalInterface
  private interface ThrowingRunnable {
    void run() throws Exception;
  }
}
