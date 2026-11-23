package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import ar.edu.utn.frc.tup.piv.llm.support.GatewayHeaders;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

/** Marcas BYOK por modelo y función que hace el ADMIN, contra Postgres. */
@Transactional
@TestPropertySource(properties = "llm.student-keys.admitted-providers=openai,gemini")
class ByokModelAdminIT extends AbstractIntegrationIT {
  private static final String ROUTE = "/api/llm/admin/byok-models";

  private final UUID otherOrganization = UUID.randomUUID();
  private UUID gemini;
  private UUID openAi;
  /** Modelo de credencial de la organización (no BYOK). */
  private UUID groq;
  /** Modelo de una credencial de OpenAI, proveedor admitido: tampoco es BYOK. */
  private UUID credentialOpenAi;
  private UUID foreign;

  @BeforeEach
  void seed() {
    // La base se comparte entre clases: las marcas que dejaron otras (el test se revierte) no cuentan aquí.
    jdbc.update("delete from llm.byok_enabled_model where organization_id = ?", TestOrganization.ID);
    gemini = deployment("gemini", "{}", TestOrganization.ID, "gemini-2.5-flash");
    openAi = deployment("openai-compatible", "{\"baseUrl\":\"https://api.openai.com/v1\"}", TestOrganization.ID,
        "gpt-4.1-mini");
    // Modelo de una credencial de la organización: ya no es BYOK.
    groq = ByokCatalogSeed.credentialModel(jdbc, TEACHER, TestOrganization.ID, "openai-compatible",
        "{\"baseUrl\":\"https://api.groq.com/openai/v1\"}", "llama-3");
    credentialOpenAi = ByokCatalogSeed.credentialModel(jdbc, TEACHER, TestOrganization.ID, "openai-compatible",
        "{\"baseUrl\":\"https://api.openai.com/v1\"}", "gpt-from-credential");
    foreign = deployment("gemini", "{}", otherOrganization, "gemini-other-org");
  }

  private UUID deployment(String providerKey, String config, UUID organization, String model) {
    return ByokCatalogSeed.catalogModel(jdbc, TEACHER, organization, null, providerKey, config, model);
  }

  private MockHttpServletRequestBuilder admin(MockHttpServletRequestBuilder request) {
    return GatewayHeaders.humanAs(GatewayHeaders.ADMIN, "ADMIN").apply(request)
        .header("X-Organization-Id", TestOrganization.ID.toString()).contentType(MediaType.APPLICATION_JSON);
  }

  private JsonNode call(MockHttpServletRequestBuilder request, int status) throws Exception {
    var response = mvc.perform(request).andReturn().getResponse();
    assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(status);
    return json.readTree(response.getContentAsString());
  }

  private static String marks(String... entries) {
    return "{\"models\":[" + String.join(",", entries) + "]}";
  }

  private static String mark(UUID deployment, boolean tutor, boolean codeAgent) {
    return "{\"deployment_id\":\"" + deployment + "\",\"tutor_enabled\":" + tutor + ",\"code_agent_enabled\":"
        + codeAgent + "}";
  }

  private static JsonNode find(JsonNode listing, UUID deployment) {
    for (JsonNode item : listing.get("models")) {
      if (deployment.toString().equals(item.get("deployment_id").asText())) {
        return item;
      }
    }
    return null;
  }

  @Test
  void theListingOffersTheCatalogModelsOfTheOrganizationWithBothMarksOff() throws Exception {
    JsonNode listing = call(admin(get(ROUTE)), 200);

    // Otros ITs siembran el mismo catálogo en la base compartida: se comprueban los despliegues propios, no el total.
    assertThat(find(listing, openAi)).isNotNull();
    assertThat(find(listing, groq)).isNull();
    assertThat(find(listing, foreign)).isNull();
    JsonNode item = find(listing, gemini);
    assertThat(item.get("provider").asText()).isEqualTo("gemini");
    assertThat(item.get("model_id").asText()).isEqualTo("gemini-2.5-flash");
    assertThat(item.get("display_name").asText()).isNotBlank();
    assertThat(item.get("tutor_enabled").asBoolean()).isFalse();
    assertThat(item.get("code_agent_enabled").asBoolean()).isFalse();
  }

  @Test
  void theListingNeverOffersTheModelsOfTheOrganizationCredentials() throws Exception {
    JsonNode listing = call(admin(get(ROUTE)), 200);

    assertThat(find(listing, credentialOpenAi)).isNull();
    assertThat(find(listing, groq)).isNull();
    assertThat(find(listing, openAi)).isNotNull();
  }

  @Test
  void aCredentialModelIsRejectedWith422AndStoresNothing() throws Exception {
    JsonNode problem = call(admin(put(ROUTE).content(marks(mark(credentialOpenAi, false, true)))), 422);

    assertThat(problem.get("code").asText()).isEqualTo("VALIDATION_ERROR");
    assertThat(storedRows()).isZero();
  }

  @Test
  void theAdminReplacesTheMarksAndWhatDoesNotComeLosesItsMark() throws Exception {
    JsonNode saved = call(admin(put(ROUTE).content(marks(mark(gemini, false, true), mark(openAi, false, true)))), 200);

    assertThat(find(saved, gemini).get("code_agent_enabled").asBoolean()).isTrue();
    assertThat(find(saved, gemini).get("tutor_enabled").asBoolean()).isFalse();
    assertThat(find(saved, openAi).get("code_agent_enabled").asBoolean()).isTrue();
    assertThat(find(call(admin(get(ROUTE)), 200), openAi).get("tutor_enabled").asBoolean()).isFalse();

    JsonNode replaced = call(admin(put(ROUTE).content(marks(mark(gemini, false, true)))), 200);

    assertThat(find(replaced, gemini).get("code_agent_enabled").asBoolean()).isTrue();
    assertThat(find(replaced, openAi).get("tutor_enabled").asBoolean()).isFalse();
    assertThat(find(replaced, openAi).get("code_agent_enabled").asBoolean()).isFalse();
    assertThat(jdbc.queryForObject("select count(*) from llm.byok_enabled_model where organization_id = ?",
        Integer.class, TestOrganization.ID)).isEqualTo(1);
  }

  @Test
  void theTutorMarkIsRejected() throws Exception {
    JsonNode problem = call(admin(put(ROUTE).content(marks(mark(gemini, true, true)))), 422);

    assertThat(problem.get("errors").get(0).get("code").asText()).isEqualTo("BYOK_TUTOR_NOT_ALLOWED");
    assertThat(jdbc.queryForObject("select count(*) from llm.byok_enabled_model where organization_id = ?"
        + " and deployment_id = ?", Integer.class, TestOrganization.ID, gemini)).isZero();
  }

  @Test
  void aModelWithBothMarksOffIsNotStored() throws Exception {
    call(admin(put(ROUTE).content(marks(mark(gemini, false, false)))), 200);

    assertThat(jdbc.queryForObject("select count(*) from llm.byok_enabled_model where organization_id = ?",
        Integer.class, TestOrganization.ID)).isZero();
  }

  private static String accept(UUID deployment, boolean codeAgent) {
    return "{\"deployment_id\":\"" + deployment + "\",\"tutor_enabled\":false,\"code_agent_enabled\":"
        + codeAgent + ",\"accepted_for_assisted_levels\":true}";
  }

  private int storedRows() {
    return jdbc.queryForObject("select count(*) from llm.byok_enabled_model where organization_id = ?",
        Integer.class, TestOrganization.ID);
  }

  @Test
  void aNewAcceptanceWithoutAFunctionIsRejectedAndNothingChanges() throws Exception {
    call(admin(put(ROUTE).content(marks(mark(gemini, false, true)))), 200);

    JsonNode problem = call(admin(put(ROUTE).content(marks(mark(gemini, false, true), accept(openAi, false)))), 422);

    assertThat(problem.get("errors").get(0).get("field").asText()).isEqualTo("models");
    assertThat(problem.get("errors").get(0).toString()).contains(openAi.toString());
    assertThat(storedRows()).isEqualTo(1);
  }

  @Test
  void turningOffAnAcceptedModelStillWorksAndDropsItsRow() throws Exception {
    call(admin(put(ROUTE).content(marks(accept(openAi, true)))), 200);
    assertThat(storedRows()).isEqualTo(1);

    call(admin(put(ROUTE).content(marks(accept(openAi, false)))), 200);

    assertThat(storedRows()).isZero();
  }

  @Test
  void acceptingTogetherWithTheCodeAgentStoresWhoAndWhen() throws Exception {
    JsonNode saved = call(admin(put(ROUTE).content(marks(accept(openAi, true)))), 200);

    assertThat(find(saved, openAi).get("code_agent_enabled").asBoolean()).isTrue();
    assertThat(jdbc.queryForObject("select accepted_for_assisted_levels and accepted_by is not null"
        + " and accepted_at is not null from llm.byok_enabled_model where organization_id = ? and deployment_id = ?",
        Boolean.class, TestOrganization.ID, openAi)).isTrue();
  }

  @Test
  void unknownForeignAndOutOfCatalogDeploymentsAreRejectedWithoutStoringAnything() throws Exception {
    call(admin(put(ROUTE).content(marks(mark(gemini, false, true)))), 200);

    for (String attempt : new String[] {marks(mark(gemini, false, true), mark(UUID.randomUUID(), false, true)),
        marks(mark(gemini, false, true), mark(foreign, false, true)),
        marks(mark(gemini, false, true), mark(groq, false, true)),
        marks(mark(gemini, false, true), mark(gemini, false, true)), "{}"}) {
      JsonNode problem = call(admin(put(ROUTE).content(attempt)), 422);
      assertThat(problem.get("code").asText()).isEqualTo("VALIDATION_ERROR");
    }
    assertThat(jdbc.queryForObject("select count(*) from llm.byok_enabled_model where organization_id = ?",
        Integer.class, TestOrganization.ID)).isEqualTo(1);
    assertThat(jdbc.queryForObject("select count(*) from llm.byok_enabled_model where organization_id = ?",
        Integer.class, otherOrganization)).isZero();
  }

  @Test
  void onlyTheAdminReadsOrChangesTheMarks() throws Exception {
    var teacher = GatewayHeaders.humanAs(TEACHER, "PROFESSOR");
    for (MockHttpServletRequestBuilder request : new MockHttpServletRequestBuilder[] {get(ROUTE),
        put(ROUTE).content(marks())}) {
      var response = mvc.perform(teacher.apply(request).header("X-Organization-Id", TestOrganization.ID.toString())
          .contentType(MediaType.APPLICATION_JSON)).andReturn().getResponse();
      assertThat(response.getStatus()).isEqualTo(403);
    }
    assertThat(mvc.perform(get(ROUTE)).andReturn().getResponse().getStatus()).isIn(401, 403);
  }
}
