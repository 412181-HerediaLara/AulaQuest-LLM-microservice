package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.TestPropertySource;

/** HU 10087: "Probar conexión" tiene un tope por usuario y por minuto. */
@TestPropertySource(properties = "llm.providers.connection-test.max-per-minute=2")
class ConnectionTestRateLimitIT extends AbstractIntegrationIT {
  private static final String TEST = "/api/llm/me/provider-credentials/connection-test";

  private MockHttpServletResponse probe(UUID teacher) throws Exception {
    return mvc.perform(post(TEST).header("X-Principal-Type", "user").header("X-User-Id", teacher.toString())
            .header("X-User-Roles", "PROFESSOR").contentType(MediaType.APPLICATION_JSON)
            .content("{\"provider_key\":\"fake\",\"configuration\":{},\"secrets\":{}}"))
        .andReturn().getResponse();
  }

  @Test
  void afterTheLimitTheTeacherWaitsAndOthersAreNotAffected() throws Exception {
    UUID ana = UUID.randomUUID();

    assertThat(probe(ana).getStatus()).isEqualTo(200);
    assertThat(probe(ana).getStatus()).isEqualTo(200);
    var limited = probe(ana);

    assertThat(limited.getStatus()).isEqualTo(429);
    assertThat(limited.getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
    assertThat(json.readTree(limited.getContentAsString()).get("error").asText()).isEqualTo("rate_limited");
    assertThat(Integer.parseInt(limited.getHeader("Retry-After"))).isBetween(1, 60);
    assertThat(probe(UUID.randomUUID()).getStatus()).isEqualTo(200);
  }
}
