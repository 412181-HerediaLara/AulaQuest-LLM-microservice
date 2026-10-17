package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

/** HU 10087 con la configuración de producción: una URL de proveedor que apunta a la red
 * interna, a la propia máquina o a los metadatos de la nube no se prueba ni se guarda (SSRF).
 * Los demás ITs admiten localhost para hablar con proveedores de mentira. */
@Transactional
@TestPropertySource(properties = "llm.providers.allow-private-endpoints=false")
class ProviderEndpointGuardIT extends AbstractIntegrationIT {
  private static final String BASE = "/api/llm/admin/provider-credentials";
  private static final List<String> INTERNAL = List.of(
      "https://127.0.0.1/v1", "http://localhost:11434/v1", "https://10.1.2.3/v1", "https://169.254.169.254/v1");

  private static MockHttpServletRequestBuilder admin(MockHttpServletRequestBuilder request) {
    return request
        .header("X-Principal-Type", "user")
        .header("X-User-Id", UUID.randomUUID().toString())
        .header("X-User-Roles", "ADMIN")
        .contentType(MediaType.APPLICATION_JSON);
  }

  private static String credential(String name, String url) {
    return "{\"provider_key\":\"openai-compatible\",\"display_name\":\"" + name + "\",\"configuration\":"
        + "{\"baseUrl\":\"" + url + "\"},\"secrets\":{\"apiKey\":\"gsk_abcdefghij1234a91F\"}}";
  }

  private JsonNode problem(MockHttpServletRequestBuilder request) throws Exception {
    String content = mvc.perform(admin(request)).andExpect(status().isUnprocessableEntity())
        .andReturn().getResponse().getContentAsString();
    return json.readTree(content);
  }

  @Test
  void anInternalProviderAddressIsNeitherTestedNorSaved() throws Exception {
    String name = "Interno " + UUID.randomUUID();

    for (String url : INTERNAL) {
      JsonNode created = problem(post(BASE).content(credential(name, url)));
      assertThat(created.get("provider_code").asText()).isEqualTo("INVALID_CONFIGURATION");
      // El alta global redacta los mensajes del adapter: el front distingue el caso por provider_code.
      assertThat(created.get("detail").asText()).doesNotContain(url);

      JsonNode tested = problem(post(BASE + "/connection-test").content(
          "{\"provider_key\":\"openai-compatible\",\"configuration\":{\"baseUrl\":\"" + url + "\"},"
              + "\"secrets\":{\"apiKey\":\"gsk_abcdefghij1234a91F\"}}"));
      assertThat(tested.get("provider_code").asText()).isEqualTo("INVALID_CONFIGURATION");
    }

    String listed = mvc.perform(admin(get(BASE))).andExpect(status().isOk())
        .andReturn().getResponse().getContentAsString();
    assertThat(listed).doesNotContain(name);
  }
}
