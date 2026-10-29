package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

/**
 * Flujo real por HTTP contra PostgreSQL para el proveedor embedding-only:
 * alta de la credencial, "Probar conexión", registro del modelo y asignación a
 * la función {@code EMBEDDING}. Usa {@link SyntheticLocalEmbeddingProvider} en
 * lugar del motor ONNX real, porque el fixture replica la declaración del
 * adaptador sin cargar el modelo en memoria.
 */
@Transactional
@Import(EmbeddingOnlyProviderRegistrationIT.TestProviders.class)
class EmbeddingOnlyProviderRegistrationIT extends AbstractIntegrationIT {
  private static final String BASE = "/api/llm/admin";
  private static final UUID ADMIN = UUID.randomUUID();
  private static final String MODEL = "multilingual-e5-base";

  private static MockHttpServletRequestBuilder admin(MockHttpServletRequestBuilder request) {
    return request
        .header("X-Principal-Type", "user")
        .header("X-User-Id", ADMIN.toString())
        .header("X-User-Roles", "ADMIN")
        .contentType(MediaType.APPLICATION_JSON);
  }

  private JsonNode body(MockHttpServletRequestBuilder request, int expectedStatus) throws Exception {
    var result = mvc.perform(admin(request)).andExpect(status().is(expectedStatus)).andReturn();
    String content = result.getResponse().getContentAsString();
    return content.isEmpty() ? json.nullNode() : json.readTree(content);
  }

  private String createCredential() throws Exception {
    return body(post(BASE + "/provider-credentials").content(
        "{\"provider_key\":\"onnx-local\",\"display_name\":\"ONNX local " + UUID.randomUUID()
            + "\",\"configuration\":{},\"secrets\":{}}"), 200).get("id").asText();
  }

  private JsonNode register(String credentialId, String kind) throws Exception {
    String suffix = kind == null ? "" : ",\"kind\":\"" + kind + "\"";
    return body(post(BASE + "/provider-credentials/" + credentialId + "/models")
        .content("{\"model_id\":\"" + MODEL + "\"" + suffix + "}"), 200);
  }

  @Test
  void anEmbeddingOnlyProviderIsDiscoveredRegisteredAndAssignedAsEmbedding() throws Exception {
    String credential = createCredential();

    var probe = body(post(BASE + "/provider-credentials/" + credential + "/connection-test"), 200);
    assertThat(probe.get("models")).hasSize(1);
    assertThat(probe.get("models").get(0).get("model_id").asText()).isEqualTo(MODEL);
    assertThat(probe.get("models").get(0).get("kind").asText()).isEqualTo("embedding");

    var registered = register(credential, null);
    assertThat(registered.get("kind").asText()).isEqualTo("embedding");
    String deployment = registered.get("id").asText();

    // El mismo modelo con el mismo tipo sigue siendo idempotente.
    assertThat(register(credential, "embedding").get("id").asText()).isEqualTo(deployment);

    mvc.perform(admin(put("/api/llm/model-assignments/embedding"))
            .header("Idempotency-Key", UUID.randomUUID().toString())
            .content("{\"model_deployment_id\":\"" + deployment + "\"}"))
        .andExpect(status().isOk());

    assertThat(jdbc.queryForObject(
        "select model_deployment_id from llm.function_model_config where function='embedding'", UUID.class))
        .isEqualTo(UUID.fromString(deployment));
  }

  @Test
  void aChatRequestOnAnEmbeddingOnlyProviderIsRejectedAndNothingIsPersisted() throws Exception {
    String credential = createCredential();

    var rejected = body(post(BASE + "/provider-credentials/" + credential + "/models")
        .content("{\"model_id\":\"" + MODEL + "\",\"kind\":\"chat\"}"), 400);

    assertThat(rejected.get("error").asText()).isEqualTo("validation_error");
    assertThat(rejected.get("field").asText()).isEqualTo("model_id");
    assertThat(rejected.get("detail").asText()).contains("solo genera embeddings");
    assertThat(jdbc.queryForObject(
        "select count(*) from llm.model_deployments where credential_id=?", Long.class,
        UUID.fromString(credential))).isZero();
  }

  @Test
  void reRegisteringALegacyChatModelIsRejectedInsteadOfReturningItAsSuccess() throws Exception {
    String credential = createCredential();
    UUID legacy = UUID.randomUUID();
    jdbc.update("insert into llm.model_deployments(id,credential_id,provider_key,adapter_version,"
            + "model_id,model_version,capabilities,evaluator_state) values (?,?,'onnx-local','1',?,"
            + "'provider-managed',cast(? as jsonb),'CANDIDATE')",
        legacy, UUID.fromString(credential), MODEL, "{\"kind\":\"chat\"}");

    var rejected = body(post(BASE + "/provider-credentials/" + credential + "/models")
        .content("{\"model_id\":\"" + MODEL + "\"}"), 400);

    assertThat(rejected.get("error").asText()).isEqualTo("validation_error");
    assertThat(rejected.get("detail").asText()).contains("ya está registrado como chat");
    assertThat(jdbc.queryForObject(
        "select capabilities->>'kind' from llm.model_deployments where id=?", String.class, legacy))
        .isEqualTo("chat");
  }

  @TestConfiguration(proxyBeanMethods = false)
  static class TestProviders {
    @Bean
    SyntheticLocalEmbeddingProvider syntheticLocalEmbeddingProvider() {
      return new SyntheticLocalEmbeddingProvider();
    }
  }
}
