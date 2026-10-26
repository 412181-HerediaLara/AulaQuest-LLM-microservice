package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.net.URI;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** HU 10087: "Probar conexión" con key nueva tiene un tope por usuario y por minuto;
 * la de una credencial guardada no, porque la cubre el caché por credencial. */
@TestPropertySource(properties = "llm.providers.connection-test.max-per-minute=10")
class ConnectionTestRateLimitIT extends AbstractIntegrationIT {
  private static final String TEST = "/api/llm/me/provider-credentials/connection-test";

  private static final String KEYS = "/api/llm/me/provider-credentials";

  private static final String FAKE_KEY = "{\"provider_key\":\"fake\",\"configuration\":{},\"secrets\":{}}";

  private MockHttpServletResponse as(UUID teacher, MockHttpServletRequestBuilder request) throws Exception {
    return mvc.perform(request.header("X-Principal-Type", "user").header("X-User-Id", teacher.toString())
            .header("X-User-Roles", "PROFESSOR").contentType(MediaType.APPLICATION_JSON))
        .andReturn().getResponse();
  }

  private MockHttpServletResponse probe(UUID teacher) throws Exception {
    return as(teacher, post(TEST).content(FAKE_KEY));
  }

  @Test
  void afterTheLimitTheTeacherWaitsAndOthersAreNotAffected() throws Exception {
    UUID ana = UUID.randomUUID();

    for (int i = 0; i < 10; i++) {
      assertThat(probe(ana).getStatus()).isEqualTo(200);
    }
    var limited = probe(ana);

    assertThat(limited.getStatus()).isEqualTo(429);
    assertThat(limited.getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
    assertThat(json.readTree(limited.getContentAsString()).get("error").asText()).isEqualTo("rate_limited");
    assertThat(Integer.parseInt(limited.getHeader("Retry-After"))).isBetween(1, 60);
    assertThat(probe(UUID.randomUUID()).getStatus()).isEqualTo(200);
  }

  @Test
  void anEncodedPathStillCountsTowardsTheLimit() throws Exception {
    UUID ana = UUID.randomUUID();
    URI encoded = URI.create("/api/llm/me/provider-credentials/connection%2Dtest");

    for (int i = 0; i < 10; i++) {
      assertThat(as(ana, post(encoded).content(FAKE_KEY)).getStatus()).isEqualTo(200);
    }
    assertThat(probe(ana).getStatus()).isEqualTo(429);
  }

  @Test
  void savedCredentialsAreNotLimitedEvenInABurst() throws Exception {
    UUID ana = UUID.randomUUID();
    String saved = json.readTree(as(ana, post(KEYS).content(
            "{\"provider_key\":\"fake\",\"display_name\":\"Ráfaga " + UUID.randomUUID()
                + "\",\"configuration\":{},\"secrets\":{}}")).getContentAsString())
        .get("id").asText();

    for (int i = 0; i < 20; i++) {
      assertThat(as(ana, post(KEYS + "/" + saved + "/connection-test")).getStatus()).isEqualTo(200);
    }
    assertThat(probe(ana).getStatus()).isEqualTo(200);
  }

  private int asAdmin(UUID admin, String path) throws Exception {
    return mvc.perform(post(path).header("X-Principal-Type", "user").header("X-User-Id", admin.toString())
            .header("X-User-Roles", "ADMIN").contentType(MediaType.APPLICATION_JSON).content(FAKE_KEY))
        .andReturn().getResponse().getStatus();
  }

  @Test
  void theGlobalNewKeyRouteIsLimitedToo() throws Exception {
    UUID admin = UUID.randomUUID();
    String global = "/api/llm/admin/provider-credentials/connection-test";

    for (int i = 0; i < 10; i++) {
      assertThat(asAdmin(admin, global)).isEqualTo(200);
    }
    assertThat(asAdmin(admin, global)).isEqualTo(429);
  }

  @Test
  void theCourseNewKeyRouteIsLimitedToo() throws Exception {
    UUID admin = UUID.randomUUID();
    String course = "/api/llm/courses/" + UUID.randomUUID() + "/provider-credentials/connection-test";

    for (int i = 0; i < 10; i++) {
      assertThat(asAdmin(admin, course)).isEqualTo(200);
    }
    assertThat(asAdmin(admin, course)).isEqualTo(429);
  }

  @Test
  void anEncodedSavedCredentialPathDoesNotCount() throws Exception {
    UUID ana = UUID.randomUUID();
    String saved = json.readTree(as(ana, post(KEYS).content(
            "{\"provider_key\":\"fake\",\"display_name\":\"Codificada " + UUID.randomUUID()
                + "\",\"configuration\":{},\"secrets\":{}}")).getContentAsString())
        .get("id").asText();
    URI encoded = URI.create(KEYS + "/" + saved + "/connection%2Dtest");

    for (int i = 0; i < 15; i++) {
      assertThat(as(ana, post(encoded)).getStatus()).isEqualTo(200);
    }
    assertThat(probe(ana).getStatus()).isEqualTo(200);
  }
}
