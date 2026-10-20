package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Tarjeta "Moderador del chat": proveedores de la moderación, solo lectura. */
@DisplayName("Proveedores de la moderación del chat (ADMIN)")
class ModerationProvidersAdminIT extends AbstractIntegrationIT {

  private static final String PATH = "/api/llm/admin/moderation/providers";

  private static MockHttpServletRequestBuilder gatewayUser(String roles) {
    return get(PATH)
        .header("X-Principal-Type", "user")
        .header("X-User-Id", UUID.randomUUID().toString())
        .header("X-User-Roles", roles)
        .header("X-Request-Id", "req-moderation-providers");
  }

  @Test
  @DisplayName("Un ADMIN ve el ruteo configurado sin claves ni URLs")
  void anAdminSeesTheConfiguredRouting() throws Exception {
    var response = mvc.perform(gatewayUser("ADMIN")).andReturn().getResponse();

    assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(200);
    var body = json.readTree(response.getContentAsString());
    assertThat(body.get("routing_mode").asText()).isIn("PRIORITY", "ROUND_ROBIN");
    assertThat(body.get("providers").get(0).get("provider").asText()).isEqualTo("llama-guard");
    assertThat(body.get("providers").get(0).get("position").asInt()).isEqualTo(1);
    assertThat(response.getContentAsString())
        .doesNotContain("api_key").doesNotContain("base_url").doesNotContain("http");
  }

  @Test
  @DisplayName("Un docente sin ADMIN recibe 403 con ProblemDetail")
  void aProfessorIsForbidden() throws Exception {
    var response = mvc.perform(gatewayUser("PROFESSOR")).andReturn().getResponse();

    assertThat(response.getStatus()).isEqualTo(403);
    assertThat(json.readTree(response.getContentAsString()).get("status").asInt()).isEqualTo(403);
  }

  @Test
  @DisplayName("Sin identidad del Gateway responde 401")
  void anAnonymousCallerIsUnauthorized() throws Exception {
    var response = mvc.perform(get(PATH)).andReturn().getResponse();

    assertThat(response.getStatus()).isEqualTo(401);
  }
}
