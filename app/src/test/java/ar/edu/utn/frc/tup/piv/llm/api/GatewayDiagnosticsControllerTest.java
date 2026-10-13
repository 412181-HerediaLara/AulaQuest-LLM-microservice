package ar.edu.utn.frc.tup.piv.llm.api;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.GatewayDiagnosticsController;
import ar.edu.utn.frc.tup.piv.llm.configuration.IdentityHeaders;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

class GatewayDiagnosticsControllerTest {

  private final GatewayDiagnosticsController controller = new GatewayDiagnosticsController();

  @Test
  void pingReturnsHeadersAndServiceIdWithoutAuth() {
    MockHttpServletRequest request = new MockHttpServletRequest();
    request.setRequestURI("/api/llm/public/ping");
    request.addHeader(IdentityHeaders.REQUEST_ID, "req-123");

    Map<String, Object> res = controller.ping(request);

    assertThat(res.get("service")).isEqualTo("llm-service");
    assertThat(res.get("path")).isEqualTo("/api/llm/public/ping");
    assertThat(res.get("principal")).isNull();
    @SuppressWarnings("unchecked")
    Map<String, String> headers = (Map<String, String>) res.get("received_headers");
    assertThat(headers.get(IdentityHeaders.REQUEST_ID)).isEqualTo("req-123");
  }

  @Test
  void pingUsesExactlyTheSnakeCaseTopLevelKeys() {
    MockHttpServletRequest request = new MockHttpServletRequest();
    request.setRequestURI("/api/llm/public/ping");

    Map<String, Object> res = controller.ping(request);

    assertThat(res.keySet())
        .containsExactlyInAnyOrder("service", "path", "received_headers", "principal", "authorities")
        .doesNotContain("receivedHeaders");
  }

  @Test
  void whoamiReturnsPrincipalAndAuthoritiesWhenAuthenticated() {
    MockHttpServletRequest request = new MockHttpServletRequest();
    request.setRequestURI("/api/llm/whoami");
    var auth =
        UsernamePasswordAuthenticationToken.authenticated(
            "user-uuid", null, List.of(new SimpleGrantedAuthority("ROLE_PROFESSOR")));

    Map<String, Object> res = controller.whoami(request, auth);

    assertThat(res.get("service")).isEqualTo("llm-service");
    assertThat(res.get("principal")).isEqualTo("user-uuid");
    @SuppressWarnings("unchecked")
    List<String> authorities = (List<String>) res.get("authorities");
    assertThat(authorities).containsExactly("ROLE_PROFESSOR");
  }

  @Test
  void internalReturnsServicePrincipal() {
    MockHttpServletRequest request = new MockHttpServletRequest();
    request.setRequestURI("/api/llm/internal");
    var auth =
        UsernamePasswordAuthenticationToken.authenticated(
            "practice-service",
            null,
            List.of(
                new SimpleGrantedAuthority("ROLE_MS"),
                new SimpleGrantedAuthority("llm.golden-set.manage")));

    Map<String, Object> res = controller.internal(request, auth);

    assertThat(res.get("service")).isEqualTo("llm-service");
    assertThat(res.get("principal")).isEqualTo("practice-service");
  }
}
