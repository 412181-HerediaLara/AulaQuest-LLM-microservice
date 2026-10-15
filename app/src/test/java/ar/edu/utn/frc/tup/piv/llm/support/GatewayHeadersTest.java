package ar.edu.utn.frc.tup.piv.llm.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

class GatewayHeadersTest {

  @Test
  void humanIdentityHasNoServiceHeaders() {
    MockHttpServletRequest request =
        GatewayHeaders.humanAs(GatewayHeaders.PROFESSOR, "PROFESSOR")
            .apply(get("/test"))
            .buildRequest(null);

    assertThat(request.getHeader("X-Principal-Type")).isEqualTo("user");
    assertThat(request.getHeader("X-User-Id")).isEqualTo(GatewayHeaders.PROFESSOR.toString());
    assertThat(request.getHeader("X-User-Roles")).isEqualTo("PROFESSOR");
    assertThat(request.getHeader("X-Session-Id")).isNotBlank();
    assertThat(request.getHeader("X-Service-Id")).isNull();
    assertThat(request.getHeader("X-Service-Scopes")).isNull();
  }

  @Test
  void serviceIdentityHasNoHumanHeaders() {
    MockHttpServletRequest request =
        GatewayHeaders.serviceAs("practice-service", "llm.tutor.interact", "llm.rag.query")
            .apply(get("/test"))
            .buildRequest(null);

    assertThat(request.getHeader("X-Principal-Type")).isEqualTo("service");
    assertThat(request.getHeader("X-Service-Id")).isEqualTo("practice-service");
    assertThat(request.getHeader("X-Service-Scopes")).isEqualTo("llm.tutor.interact llm.rag.query");
    assertThat(request.getHeader("X-User-Id")).isNull();
    assertThat(request.getHeader("X-User-Roles")).isNull();
    assertThat(request.getHeader("X-Session-Id")).isNull();
  }
}
