package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import ar.edu.utn.frc.tup.piv.llm.support.GatewayHeaders;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

/** El ADMIN carga proveedores y modelos BYOK sin credencial del sistema, contra Postgres. */
@Transactional
@TestPropertySource(properties = "llm.student-keys.admitted-providers=openai,gemini")
class ByokProviderAdminIT extends AbstractIntegrationIT {
  private static final String PROVIDERS = "/api/llm/admin/byok-providers";
  private static final String MODELS = "/api/llm/admin/byok-models";
  private static final String CATALOG = MODELS + "/catalog";
  private static final String SETTINGS = "/api/llm/admin/student-keys/settings";
  private static final String OTHER_URL = "https://llm.example.org/v1";

  private static MockHttpServletRequestBuilder admin(MockHttpServletRequestBuilder request) {
    return GatewayHeaders.humanAs(GatewayHeaders.ADMIN, "ADMIN").apply(request)
        .header("X-Organization-Id", TestOrganization.ID.toString()).contentType(MediaType.APPLICATION_JSON);
  }

  private JsonNode call(MockHttpServletRequestBuilder request, int status) throws Exception {
    var response = mvc.perform(admin(request)).andReturn().getResponse();
    assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(status);
    String content = response.getContentAsString();
    return content.isEmpty() ? json.nullNode() : json.readTree(content);
  }

  private JsonNode createOther() throws Exception {
    return call(post(PROVIDERS).content("{\"label\":\"Mi proveedor\",\"base_url\":\"" + OTHER_URL + "/\"}"), 201);
  }

  private JsonNode model(UUID deployment) throws Exception {
    for (JsonNode item : call(get(MODELS), 200).get("models")) {
      if (deployment.toString().equals(item.get("deployment_id").asText())) {
        return item;
      }
    }
    return null;
  }

  private static JsonNode named(JsonNode listing, String provider) {
    for (JsonNode item : listing.get("providers")) {
      if (provider.equals(item.get("provider").asText())) {
        return item;
      }
    }
    return null;
  }

  @Test
  void anotherOrganizationCannotSeeOrDeleteTheProvider() throws Exception {
    JsonNode provider = createOther();
    UUID otherOrganization = UUID.randomUUID();
    var listing = GatewayHeaders.humanAs(GatewayHeaders.ADMIN, "ADMIN").apply(get(PROVIDERS))
        .header("X-Organization-Id", otherOrganization.toString());
    var listResponse = mvc.perform(listing).andReturn().getResponse();
    assertThat(listResponse.getStatus()).isEqualTo(200);
    assertThat(json.readTree(listResponse.getContentAsString()).get("providers").toString())
        .doesNotContain(provider.get("id").asText());
    var deletion = GatewayHeaders.humanAs(GatewayHeaders.ADMIN, "ADMIN")
        .apply(delete(PROVIDERS + "/" + provider.get("id").asText()))
        .header("X-Organization-Id", otherOrganization.toString());
    var response = mvc.perform(deletion).andReturn().getResponse();
    assertThat(response.getStatus()).isEqualTo(404);
    assertThat(response.getContentType()).startsWith("application/problem+json");
    assertThat(json.readTree(response.getContentAsString()).get("status").asInt()).isEqualTo(404);
  }
  @Test
  void theListingOffersTheFixedListAndNothingElseUntilAProviderIsLoaded() throws Exception {
    JsonNode listing = call(get(PROVIDERS), 200);

    assertThat(listing.get("known")).extracting(item -> item.get("known_id").asText())
        .contains("openai", "groq", "openrouter", "opencode", "deepseek", "mistral", "together", "xai");
    assertThat(listing.get("known").get(1).get("base_url").asText()).isEqualTo("https://api.groq.com/openai/v1");
    assertThat(named(listing, "api-groq-com")).isNull();
  }

  @Test
  void aKnownProviderIsCreatedAndAnOtherOneKeepsItsLabelAndDropsTheTrailingSlash() throws Exception {
    JsonNode known = call(post(PROVIDERS).content("{\"known_id\":\"groq\"}"), 201);
    JsonNode other = createOther();

    assertThat(known.get("provider").asText()).isEqualTo("api-groq-com");
    assertThat(known.get("known_id").asText()).isEqualTo("groq");
    assertThat(other.get("provider").asText()).isEqualTo("llm-example-org");
    assertThat(other.get("base_url").asText()).isEqualTo(OTHER_URL);
    assertThat(other.hasNonNull("known_id")).isFalse();
    JsonNode listing = call(get(PROVIDERS), 200);
    assertThat(named(listing, "llm-example-org").get("models").asInt()).isZero();
    assertThat(named(listing, "api-groq-com")).isNotNull();
    assertThat(jdbc.queryForObject("select count(*) from llm.provider_credentials where public_configuration"
        + "->>'baseUrl' = ?", Integer.class, OTHER_URL)).isZero();
  }

  @Test
  void badProvidersAreRejectedAndTheSameHostWithAnotherUrlIs409() throws Exception {
    for (String body : new String[] {"{}", "{\"known_id\":\"groq\",\"label\":\"x\",\"base_url\":\"" + OTHER_URL + "\"}",
        "{\"known_id\":\"nope\"}", "{\"label\":\"\",\"base_url\":\"" + OTHER_URL + "\"}",
        "{\"label\":\"x\",\"base_url\":\"http://llm.example.org/v1\"}",
        "{\"label\":\"x\",\"base_url\":\"https://10.0.0.5/v1\"}",
        "{\"label\":\"x\",\"base_url\":\"https://chatgpt.com/backend-api\"}",
        "{\"label\":\"x\",\"base_url\":\"https://api.anthropic.com/v1\"}",
        "{\"label\":\"x\",\"base_url\":\"https://generativelanguage.googleapis.com/v1\"}"}) {
      call(post(PROVIDERS).content(body), 422);
    }
    createOther();

    call(post(PROVIDERS).content("{\"label\":\"x\",\"base_url\":\"https://llm.example.org/otra\"}"), 409);
    // La misma URL no duplica: devuelve el proveedor que ya existe.
    JsonNode again = createOther();
    assertThat(call(get(PROVIDERS), 200).get("providers")).filteredOn(item -> "llm-example-org"
        .equals(item.get("provider").asText())).hasSize(1);
    assertThat(again.get("provider").asText()).isEqualTo("llm-example-org");
  }

  @Test
  void aModelNeedsTheRetentionAcceptedAndIsMarkedForTheCodeAgentInTheSameStep() throws Exception {
    createOther();
    String body = "{\"provider\":\"llm-example-org\",\"model_id\":\"my-model\"";

    call(post(CATALOG).content(body + "}"), 422);
    JsonNode created = call(post(CATALOG).content(body + ",\"accept_retention\":true}"), 201);

    assertThat(created.get("provider").asText()).isEqualTo("llm-example-org");
    assertThat(created.get("code_agent_enabled").asBoolean()).isTrue();
    assertThat(created.get("tutor_enabled").asBoolean()).isFalse();
    assertThat(created.get("accepted_for_assisted_levels").asBoolean()).isTrue();
    assertThat(created.get("retention_class").asText()).isEqualTo("UNKNOWN");
    assertThat(created.get("host").asText()).isEqualTo("llm.example.org");
    UUID deployment = UUID.fromString(created.get("deployment_id").asText());
    // El proveedor no está en admitted-providers: el catálogo lo admite igual (C1).
    assertThat(model(deployment).get("code_agent_enabled").asBoolean()).isTrue();
    call(post(CATALOG).content(body + ",\"accept_retention\":true}"), 409);
    call(post(CATALOG).content("{\"provider\":\"nada\",\"model_id\":\"x\",\"accept_retention\":true}"), 422);
    call(post(CATALOG).content("{\"provider\":\"llm-example-org\",\"model_id\":\"no valido!\","
        + "\"accept_retention\":true}"), 422);
    assertThat(named(call(get(PROVIDERS), 200), "llm-example-org").get("models").asInt()).isEqualTo(1);
    assertThat(jdbc.queryForObject("select count(*) from llm.model_deployments where id = ? and credential_id is null",
        Integer.class, deployment)).isEqualTo(1);
  }

  @Test
  void openAiCustomPathIsPreservedForTheModel() throws Exception {
    String url = "https://api.openai.com/custom/v1";
    call(post(PROVIDERS).content("{\"label\":\"OpenAI custom\",\"base_url\":\"" + url + "\"}"), 201);
    JsonNode created = call(post(CATALOG).content("{\"provider\":\"openai\",\"model_id\":\"gpt-custom\"}"), 201);
    var repository = new ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ByokModelRepository(jdbc);
    assertThat(repository.list(TestOrganization.ID)).filteredOn(item -> item.deploymentId().toString()
        .equals(created.get("deployment_id").asText())).singleElement()
        .satisfies(item -> assertThat(item.origin().baseUrl()).isEqualTo(url));
  }

  @Test
  void openAiWithOnlyTheHostKeepsItsApiPath() throws Exception {
    call(post(PROVIDERS).content("{\"label\":\"OpenAI host\",\"base_url\":\"https://api.openai.com/\"}"), 201);
    JsonNode created = call(post(CATALOG).content("{\"provider\":\"openai\",\"model_id\":\"gpt-host\"}"), 201);
    var repository = new ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ByokModelRepository(jdbc);
    assertThat(repository.list(TestOrganization.ID)).filteredOn(item -> item.deploymentId().toString()
        .equals(created.get("deployment_id").asText())).singleElement()
        .satisfies(item -> assertThat(item.origin().baseUrl()).isEqualTo("https://api.openai.com/v1"));
  }

  @Test
  void officialOpenAiNeedsNoAcceptance() throws Exception {
    call(post(PROVIDERS).content("{\"known_id\":\"openai\"}"), 201);

    JsonNode created = call(post(CATALOG).content("{\"provider\":\"openai\",\"model_id\":\"gpt-test\"}"), 201);

    assertThat(created.get("retention_class").asText()).isEqualTo("FORCED_NO_STORE");
    assertThat(created.get("code_agent_enabled").asBoolean()).isTrue();
  }

  @Test
  void deletingAModelOrAProviderTakesThemOutOfTheCatalog() throws Exception {
    createOther();
    JsonNode created = call(post(CATALOG).content("{\"provider\":\"llm-example-org\",\"model_id\":\"my-model\","
        + "\"accept_retention\":true}"), 201);
    UUID deployment = UUID.fromString(created.get("deployment_id").asText());

    call(delete(CATALOG + "/" + deployment), 204);
    assertThat(model(deployment)).isNull();
    call(delete(CATALOG + "/" + deployment), 404);
    call(post(CATALOG).content("{\"provider\":\"llm-example-org\",\"model_id\":\"other-model\","
        + "\"accept_retention\":true}"), 201);
    UUID provider = UUID.fromString(named(call(get(PROVIDERS), 200), "llm-example-org").get("id").asText());

    call(delete(PROVIDERS + "/" + provider), 204);
    assertThat(named(call(get(PROVIDERS), 200), "llm-example-org")).isNull();
    assertThat(jdbc.queryForObject("select count(*) from llm.byok_provider where id = ? and removed_at is not null",
        Integer.class, provider)).isEqualTo(1);
    call(delete(PROVIDERS + "/" + provider), 404);
    call(delete(PROVIDERS + "/" + UUID.randomUUID()), 404);
    // La baja libera el identificador: se puede volver a cargar el host con otra URL.
    call(post(PROVIDERS).content("{\"label\":\"x\",\"base_url\":\"https://llm.example.org/otra\"}"), 201);
  }

  @Test
  void theTeachersSwitchIsOffByDefaultAndTheAdminTurnsItOnAndOff() throws Exception {
    assertThat(call(get(SETTINGS), 200).get("teachers_can_add").asBoolean()).isFalse();

    JsonNode on = call(put(SETTINGS).content("{\"enabled\":true,\"teachers_can_add\":true}"), 200);
    assertThat(on.get("teachers_can_add").asBoolean()).isTrue();
    assertThat(call(put(SETTINGS).content("{\"enabled\":true}"), 200).get("teachers_can_add").asBoolean()).isTrue();
    assertThat(call(get(SETTINGS), 200).get("teachers_can_add").asBoolean()).isTrue();
    assertThat(call(put(SETTINGS).content("{\"enabled\":true,\"teachers_can_add\":false}"), 200)
        .get("teachers_can_add").asBoolean()).isFalse();
  }
}
