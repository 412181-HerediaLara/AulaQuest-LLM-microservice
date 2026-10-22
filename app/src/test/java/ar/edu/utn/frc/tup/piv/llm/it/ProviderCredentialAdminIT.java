package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

/** ADR-027 de punta a punta contra Postgres real, como llega por el Gateway: la
 * maqueta de Proveedores LLM (alta, probar, modelos, usado por, editar, rotar,
 * quitar y estado). Transaccional para no cambiar asignaciones de otros ITs. */
@Transactional
class ProviderCredentialAdminIT extends AbstractIntegrationIT {
  private static final String BASE = "/api/llm/admin";
  private static final UUID ADMIN = UUID.randomUUID();

  private static MockHttpServletRequestBuilder as(String role, MockHttpServletRequestBuilder request) {
    return request
        .header("X-Principal-Type", "user")
        .header("X-User-Id", ADMIN.toString())
        .header("X-User-Roles", role)
        .contentType(MediaType.APPLICATION_JSON);
  }

  private static MockHttpServletRequestBuilder admin(MockHttpServletRequestBuilder request) {
    return as("ADMIN", request);
  }

  private JsonNode body(MockHttpServletRequestBuilder request, int status) throws Exception {
    var result = mvc.perform(request).andExpect(status().is(status)).andReturn();
    String content = result.getResponse().getContentAsString();
    return content.isEmpty() ? json.nullNode() : json.readTree(content);
  }

  private String create(String providerKey, String name, String configuration) throws Exception {
    return body(admin(post(BASE + "/provider-credentials").content(
        "{\"provider_key\":\"" + providerKey + "\",\"display_name\":\"" + name + "\",\"configuration\":"
            + configuration + ",\"secrets\":{\"apiKey\":\"gsk_abcdefghij1234a91F\"}}")), 200).get("id").asText();
  }

  private static String unique(String name) {
    return name + " " + UUID.randomUUID();
  }

  @Test
  void theProvidersScreenEndToEnd() throws Exception {
    String fakeName = unique("Fake");
    String fake = create("fake", fakeName, "{}");

    var probe = body(admin(post(BASE + "/provider-credentials/connection-test")
        .content("{\"provider_key\":\"fake\",\"configuration\":{},\"secrets\":{}}")), 200);
    assertThat(probe.get("latency_ms").asLong()).isNotNegative();
    assertThat(probe.get("models")).isNotEmpty();
    assertThat(body(admin(post(BASE + "/provider-credentials/" + fake + "/connection-test")), 200).get("models"))
        .isNotEmpty();

    String tutor = body(admin(post(BASE + "/provider-credentials/" + fake + "/models")
        .content("{\"model_id\":\"fake-tutor-valid\"}")), 200).get("id").asText();
    assertThat(body(admin(post(BASE + "/provider-credentials/" + fake + "/models")
        .content("{\"model_id\":\"fake-tutor-valid\"}")), 200).get("id").asText()).isEqualTo(tutor);
    String embed = body(admin(post(BASE + "/provider-credentials/" + fake + "/models")
        .content("{\"model_id\":\"fake-embed\"}")), 200).get("kind").asText();
    assertThat(embed).isEqualTo("embedding");
    body(admin(post(BASE + "/provider-credentials/" + fake + "/models").content("{\"model_id\":\"fake-tres\"}")), 200);
    var limit = body(admin(post(BASE + "/provider-credentials/" + fake + "/models")
        .content("{\"model_id\":\"fake-cuatro\"}")), 409);
    assertThat(limit.get("error").asText()).isEqualTo("model_limit");

    mvc.perform(admin(put("/api/llm/model-assignments/moderator"))
            .header("Idempotency-Key", UUID.randomUUID().toString())
            .content("{\"model_deployment_id\":\"" + tutor + "\"}"))
        .andExpect(status().isOk());

    var cards = body(admin(get(BASE + "/provider-credentials")), 200).get("items");
    JsonNode card = null;
    for (JsonNode item : cards) {
      if (item.get("id").asText().equals(fake)) {
        card = item;
      }
    }
    assertThat(card).isNotNull();
    assertThat(card.get("models")).hasSize(3);
    assertThat(card.get("usage").get(0).get("function").asText()).isEqualTo("MODERATOR");
    assertThat(card.get("usage").get(0).get("role").asText()).isEqualTo("principal");

    var inUse = body(admin(delete(BASE + "/provider-credentials/" + fake)), 409);
    assertThat(inUse.get("error").asText()).isEqualTo("credential_in_use");
    assertThat(inUse.get("usages").get(0).asText()).startsWith("MODERATOR · principal");
    assertThat(body(admin(delete(BASE + "/model-deployments/" + tutor)), 409).get("error").asText())
        .isEqualTo("credential_in_use");

    var rotated = body(admin(put(BASE + "/provider-credentials/" + fake + "/secret").content("{\"secrets\":{}}")), 200);
    assertThat(rotated.get("rotated_at").isNull()).isFalse();
    assertThat(rotated.get("id").asText()).isEqualTo(fake);
  }

  /** Proveedor OpenAI compatible de mentira en localhost: el alta prueba la key (HU 10087) y
   * responde 401 a las keys que empiezan con {@code gsk_rechazada}. */
  private static HttpServer groqStub() throws java.io.IOException {
    HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/v1/models", exchange -> {
      String key = exchange.getRequestHeaders().getFirst("Authorization");
      boolean rejected = key == null || key.startsWith("Bearer gsk_rechazada");
      byte[] response = (rejected ? "{\"error\":{\"message\":\"Invalid API Key\"}}"
          : "{\"data\":[{\"id\":\"llama-3.3-70b-versatile\"},{\"id\":\"openai/gpt-oss-120b\"}]}")
          .getBytes(StandardCharsets.UTF_8);
      exchange.getResponseHeaders().add("Content-Type", "application/json");
      exchange.sendResponseHeaders(rejected ? 401 : 200, response.length);
      exchange.getResponseBody().write(response);
      exchange.close();
    });
    server.start();
    return server;
  }

  @Test
  void aKeyTheProviderRejectsIsNotSaved() throws Exception {
    HttpServer stub = groqStub();
    try {
      String url = "http://localhost:" + stub.getAddress().getPort() + "/v1";
      String name = unique("Groq rota");

      var rejected = body(admin(post(BASE + "/provider-credentials").content(
          "{\"provider_key\":\"openai-compatible\",\"display_name\":\"" + name + "\",\"configuration\":"
              + "{\"baseUrl\":\"" + url + "\"},\"secrets\":{\"apiKey\":\"gsk_rechazada1234a91F\"}}")), 422);

      assertThat(rejected.get("provider_code").asText()).isEqualTo("PROVIDER_HTTP_401");
      assertThat(body(admin(get(BASE + "/provider-credentials")), 200).toString()).doesNotContain(name);
    } finally {
      stub.stop(0);
    }
  }

  @Test
  void namesCannotRepeatButTwoAccountsOfTheSameProviderCoexist() throws Exception {
    HttpServer stub = groqStub();
    try {
      twoAccountsOfTheSameProvider("http://localhost:" + stub.getAddress().getPort() + "/v1");
    } finally {
      stub.stop(0);
    }
  }

  private void twoAccountsOfTheSameProvider(String url) throws Exception {
    String groqName = unique("Groq");
    String groq = create("openai-compatible", groqName, "{\"baseUrl\":\"" + url + "\"}");

    // HU 10111: una segunda cuenta de Groq, con la misma URL y otro nombre, convive con la primera.
    var secondAccount = body(admin(post(BASE + "/provider-credentials").content(
        "{\"provider_key\":\"openai-compatible\",\"display_name\":\"" + unique("Groq B") + "\",\"configuration\":"
            + "{\"baseUrl\":\"" + url + "/\"},\"secrets\":{\"apiKey\":\"gsk_abcdefghij1234zzzz\"}}")), 200);
    assertThat(secondAccount.get("id").asText()).isNotEqualTo(groq);
    assertThat(secondAccount.get("state").asText()).isEqualTo("ACTIVE");

    var sameName = body(admin(post(BASE + "/provider-credentials").content(
        "{\"provider_key\":\"anthropic\",\"display_name\":\"" + groqName.toUpperCase(java.util.Locale.ROOT)
            + "\",\"configuration\":{},\"secrets\":{\"apiKey\":\"sk-ant-api03-xyz7Qx2\"}}")), 409);
    assertThat(sameName.get("field").asText()).isEqualTo("display_name");

    String renamed = unique("Groq tutor");
    var edited = body(admin(patch(BASE + "/provider-credentials/" + groq)
        .content("{\"display_name\":\"" + renamed + "\"}")), 200);
    assertThat(edited.get("display_name").asText()).isEqualTo(renamed);
    assertThat(edited.get("mask").asText()).isEqualTo("gsk_••••a91F");
    assertThat(edited.get("configuration").get("baseUrl").asText()).isEqualTo(url);
  }

  @Test
  void aChatModelOutsideTheOpenRouterListIsA400AndNothingIsRegistered() throws Exception {
    HttpServer stub = groqStub();
    String openRouter;
    try {
      openRouter = create("openai-compatible", unique("OpenRouter"),
          "{\"baseUrl\":\"http://localhost:" + stub.getAddress().getPort() + "/v1\"}");
    } finally {
      stub.stop(0);
    }
    // El alta prueba la key contra el proveedor: se crea en el stub y se apunta a
    // OpenRouter después, sin salir a la red (la transacción del test lo deshace).
    jdbc.update("update llm.provider_credentials set public_configuration = cast(? as jsonb) where id = ?",
        "{\"baseUrl\":\"https://openrouter.ai/api/v1\"}", UUID.fromString(openRouter));

    var rejected = body(admin(post(BASE + "/provider-credentials/" + openRouter + "/models")
        .content("{\"model_id\":\"anthropic/claude-opus-4.6\"}")), 400);

    assertThat(rejected.get("error").asText()).isEqualTo("validation_error");
    assertThat(rejected.get("field").asText()).isEqualTo("model_id");
    assertThat(rejected.get("detail").asText()).contains("anthropic/claude-opus-4.6 no está disponible");
    assertThat(jdbc.queryForObject("select count(*) from llm.model_deployments where credential_id = ?",
        Integer.class, UUID.fromString(openRouter))).isZero();
  }

  @Test
  void aFreeProviderIsRemovedAndOnlyAnAdminManagesProviders() throws Exception {
    String fake = create("fake", unique("Fake libre"), "{}");
    String model = body(admin(post(BASE + "/provider-credentials/" + fake + "/models")
        .content("{\"model_id\":\"fake-libre\"}")), 200).get("id").asText();

    mvc.perform(admin(delete(BASE + "/model-deployments/" + model))).andExpect(status().isNoContent());
    mvc.perform(admin(delete(BASE + "/provider-credentials/" + fake))).andExpect(status().isOk());
    body(admin(post(BASE + "/provider-credentials/" + fake + "/connection-test")), 404);

    mvc.perform(as("PROFESSOR", patch(BASE + "/provider-credentials/" + fake).content("{}")))
        .andExpect(status().isForbidden());
    mvc.perform(admin(get(BASE + "/secret-store/status")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.store").value("LOCAL"))
        .andExpect(jsonPath("$.reachable").value(true));
  }
}
