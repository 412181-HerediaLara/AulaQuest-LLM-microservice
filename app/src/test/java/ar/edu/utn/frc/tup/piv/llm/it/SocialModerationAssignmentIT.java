package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationClassifierPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier.AssignedModerationClassifiers;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

/** La moderación social del chat se asigna como el tutor (principal y un
 * respaldo), solo con clasificadores y solo globalmente; la V169 admite la fila
 * y el Round Robin arma sus clasificadores a partir de ella. Transaccional para
 * no dejar la asignación a otros ITs. */
@Transactional
class SocialModerationAssignmentIT extends AbstractIntegrationIT {
  private static final String ADMIN_BASE = "/api/llm/admin";
  private static final String CANDIDATES = "/api/llm/model-assignments/social_moderation/candidates";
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
            "{\"provider_key\":\"fake\",\"display_name\":\"Moderación " + UUID.randomUUID()
                + "\",\"configuration\":{},\"secrets\":{\"apiKey\":\"gsk_abcdefghij1234a91F\"}}")))
        .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).get("id").asText();
    jdbc.update("update llm.provider_credentials set public_configuration=jsonb_build_object('baseUrl', ?)"
        + " where id=?", baseUrl, UUID.fromString(credential));
    return UUID.fromString(json.readTree(mvc.perform(admin(post(
            ADMIN_BASE + "/provider-credentials/" + credential + "/models").content(
            "{\"model_id\":\"" + modelId + "\"}")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.kind").value(modelId.contains("gpt-oss-20b") ? "chat" : "moderation"))
        .andReturn().getResponse().getContentAsString()).get("id").asText());
  }

  @Test
  void theSafeguardDecidesOmniBacksItUpAndTheRouterUsesThem() throws Exception {
    UUID safeguard = modelOfANewCredential("openai/gpt-oss-safeguard-20b", "https://api.groq.com/openai/v1");
    UUID omni = modelOfANewCredential("omni-moderation-latest", "https://api.openai.com/v1");

    mvc.perform(admin(put(CANDIDATES).content("{\"principal_model_deployment_id\":\"" + safeguard
            + "\",\"backups\":[{\"model_deployment_id\":\"" + omni + "\",\"priority\":1}]}")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.function").value("SOCIAL_MODERATION"))
        .andExpect(jsonPath("$.backups[0].model_deployment_id").value(omni.toString()));

    mvc.perform(admin(get(CANDIDATES)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.principal_model_deployment_id").value(safeguard.toString()));
    assertThat(jdbc.queryForObject(
        "select count(*) from llm.function_model_config where function='social_moderation'", Integer.class))
        .isEqualTo(1);

    assigned.refresh();
    assertThat(assigned.current()).hasValueSatisfying(list -> assertThat(list)
        .extracting(ModerationClassifierPort::providerId).containsExactly("llama-guard", "omni-moderation"));
    mvc.perform(admin(get(ADMIN_BASE + "/moderation/providers")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.providers[0].provider").value("llama-guard"))
        .andExpect(jsonPath("$.providers[0].model").value("openai/gpt-oss-safeguard-20b"))
        .andExpect(jsonPath("$.providers[1].provider").value("omni-moderation"));
  }

  @Test
  void aChatModelIsRejectedAndCoursesCannotOverrideIt() throws Exception {
    UUID chat = modelOfANewCredential("openai/gpt-oss-20b", "https://api.groq.com/openai/v1");

    mvc.perform(admin(put(CANDIDATES).content(
            "{\"principal_model_deployment_id\":\"" + chat + "\",\"backups\":[]}")))
        .andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.detail").value("La moderación social solo admite clasificadores de moderación"));
    mvc.perform(admin(put("/api/llm/courses/" + UUID.randomUUID() + "/model-assignments/social_moderation")
            .content("{\"principal_model_deployment_id\":\"" + chat + "\",\"backups\":[]}")))
        .andExpect(status().is4xxClientError());

    assertThat(jdbc.queryForObject(
        "select count(*) from llm.function_model_config where function='social_moderation'", Integer.class))
        .isZero();
  }
}
