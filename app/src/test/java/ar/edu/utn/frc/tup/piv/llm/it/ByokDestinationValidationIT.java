package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import ar.edu.utn.frc.tup.piv.llm.support.GatewayHeaders;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Transactional;

/** Validates unsafe BYOK model configurations through the admin endpoint. */
@Transactional
@TestPropertySource(properties = "llm.student-keys.admitted-providers=")
class ByokDestinationValidationIT extends AbstractIntegrationIT {
  @Test
  void rejectsHostCollisionsAndFalseNoStoreClaims() throws Exception {
    // Dos hosts que colisionan en el id ya no pueden ser catálogo (409 al crear el proveedor) y un modelo de
    // credencial no es BYOK: el reemplazo lo rechaza.
    UUID first = deployment("https://api.foo-bar.com/v1");
    UUID second = deployment("https://api.foo.bar.com/v1");
    check("{\"models\":[" + mark(first, "") + "," + mark(second, "") + "]}", "models");
    UUID catalog = ByokCatalogSeed.catalogModel(jdbc, TEACHER, TestOrganization.ID, null, "openai-compatible",
        "{\"baseUrl\":\"https://api.foo-bar.com/v1\"}", "catalog-model");
    check("{\"models\":[" + mark(catalog, ",\"retention_class\":\"FORCED_NO_STORE\"") + "]}",
        "retention_class");
  }

  private void check(String body, String field) throws Exception {
    var response = mvc.perform(GatewayHeaders.humanAs(GatewayHeaders.ADMIN, "ADMIN")
        .apply(put("/api/llm/admin/byok-models")).header("X-Organization-Id", TestOrganization.ID.toString())
        .contentType(MediaType.APPLICATION_JSON).content(body)).andReturn().getResponse();
    assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(422);
    assertThat(json.readTree(response.getContentAsString()).get("errors").get(0).get("field").asText())
        .isEqualTo(field);
  }

  private static String mark(UUID id, String extra) {
    return "{\"deployment_id\":\"" + id + "\",\"tutor_enabled\":false,\"code_agent_enabled\":true"
        + extra + "}";
  }

  private UUID deployment(String url) {
    UUID credential = UUID.randomUUID();
    jdbc.update("insert into llm.provider_credentials (id,provider_key,display_name,public_configuration,"
        + "secret_mask,created_by_user_id,state,scope,secret_source,secret_ref,secret_version,organization_id)"
        + " values (?,'openai-compatible',?,?::jsonb,'x',?,'ACTIVE','GLOBAL','VAULT',?,1,?)",
        credential, "System " + credential, "{\"baseUrl\":\"" + url + "\"}", TEACHER,
        "tpi/it/" + credential, TestOrganization.ID);
    UUID id = UUID.randomUUID();
    jdbc.update("insert into llm.model_deployments (id,credential_id,provider_key,adapter_version,model_id,"
        + "model_version,capabilities,evaluator_state) values (?,?,'openai-compatible','1',?,'v1','{}'::jsonb,"
        + "'CANDIDATE')", id, credential, "model-" + id);
    return id;
  }
}
