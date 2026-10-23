package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier.AssignedModerationClassifiers;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

/**
 * Una función sin modelo asignado es un estado de configuración, no una caída de
 * storage. Estos ITs pasan por el {@code @Repository} real: si la excepción nueva
 * heredara de {@code IllegalStateException}, el traductor de Spring la volvería a
 * envolver y estos casos fallarían con el 503 de storage.
 */
@Transactional
class ModelAssignmentUnassignedIT extends AbstractIntegrationIT {
  private static final String ASSIGNMENTS = "/api/llm/model-assignments";
  private static final String ADMIN_BASE = "/api/llm/admin";
  private static final UUID ADMIN = UUID.randomUUID();

  @Autowired
  private AssignedModerationClassifiers assigned;

  private static MockHttpServletRequestBuilder admin(MockHttpServletRequestBuilder request) {
    return request.header("X-Principal-Type", "user").header("X-User-Id", ADMIN.toString())
        .header("X-User-Roles", "ADMIN").header("Idempotency-Key", UUID.randomUUID().toString())
        .contentType(MediaType.APPLICATION_JSON);
  }

  private UUID modelOfANewCredential(String modelId, String baseUrl) throws Exception {
    String credential = json.readTree(mvc.perform(admin(post(ADMIN_BASE + "/provider-credentials").content(
            "{\"provider_key\":\"fake\",\"display_name\":\"Sin asignar " + UUID.randomUUID()
                + "\",\"configuration\":{},\"secrets\":{\"apiKey\":\"gsk_abcdefghij1234a91F\"}}")))
        .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).get("id").asText();
    jdbc.update("update llm.provider_credentials set public_configuration=jsonb_build_object('baseUrl', ?)"
        + " where id=?", baseUrl, UUID.fromString(credential));
    return UUID.fromString(json.readTree(mvc.perform(admin(post(
            ADMIN_BASE + "/provider-credentials/" + credential + "/models").content(
            "{\"model_id\":\"" + modelId + "\"}")))
        .andExpect(status().isOk())
        .andReturn().getResponse().getContentAsString()).get("id").asText());
  }

  @Test
  void aFunctionWithoutAssignmentAnswers200WithANullDeployment() throws Exception {
    jdbc.update("delete from llm.function_model_config where function='authoring'");

    mvc.perform(admin(get(ASSIGNMENTS + "/authoring")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.model_deployment_id").hasJsonPath())
        .andExpect(jsonPath("$.model_deployment_id").value(org.hamcrest.Matchers.nullValue()));
  }

  @Test
  void anUnassignedTutorChainAnswers404WithModelNotAssigned() throws Exception {
    jdbc.update("delete from llm.function_model_config where function='tutor'");

    mvc.perform(admin(get(ASSIGNMENTS + "/tutor/candidates")))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.error").value("model_not_assigned"))
        .andExpect(jsonPath("$.code").value("LLM_MODEL_NOT_ASSIGNED"));
  }

  @Test
  void removingTheSocialModerationAssignmentReturnsToTheConfiguredClassifiers() throws Exception {
    UUID safeguard = modelOfANewCredential("openai/gpt-oss-safeguard-20b", "https://api.groq.com/openai/v1");
    mvc.perform(admin(put(ASSIGNMENTS + "/social_moderation/candidates")
            .content("{\"principal_model_deployment_id\":\"" + safeguard + "\",\"backups\":[]}")))
        .andExpect(status().isOk());
    assigned.refresh();
    assertThat(assigned.current()).isPresent();

    jdbc.update("delete from llm.function_model_config where function='social_moderation'");
    assigned.refresh();

    assertThat(assigned.current()).isEmpty();
  }
}
