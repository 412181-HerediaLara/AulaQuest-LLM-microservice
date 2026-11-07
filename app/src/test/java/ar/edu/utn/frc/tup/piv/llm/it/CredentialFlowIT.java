package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class CredentialFlowIT extends AbstractIntegrationIT {
  static final String ADMIN = "/api/llm/admin";
  @Autowired ProviderCredentialRepository repository;

  private String credential(UUID c, String providerKey) throws Exception {
    String request =
        "{\"provider_key\":\""
            + providerKey
            + "\",\"display_name\":\""
            + providerKey + " " + c
            + "\",\"secrets\":{\"apiKey\":\"sk-test-1234567890\"}}";
    return body(mvc.perform(asTeacher(post(ADMIN + "/provider-credentials"), c).content(request))
            .andExpect(status().isOk()))
        .path("id")
        .asText();
  }

  @Test
  void credentialToActiveEvaluatorModel() throws Exception {
    UUID c = UUID.randomUUID();
    // La base es compartida: otros ITs dejan un evaluador vigente u objetivo
    // con un modelo sin key, que para este test es de otra organización y
    // frenaría select-for-calibration con 409. Se libera como lo haría el
    // propio activate de este flujo, que ya los reemplazaba.
    jdbc.update("update llm.model_deployments set evaluator_state='CANDIDATE', calibration_target=false"
        + " where evaluator_state='ACTIVE' or calibration_target");
    // Desde la HU 10087 el alta prueba la key con el proveedor: el flujo usa el proveedor fake,
    // que responde sin red, en vez de Anthropic con una key de mentira.
    String credentialId = credential(c, "fake");
    var listed =
        body(
            mvc.perform(asTeacher(get(ADMIN + "/provider-credentials"), c))
                .andExpect(status().isOk()));
    assertThat(listed.path("items").toString())
        .contains(credentialId)
        .doesNotContain("sk-test-1234567890");

    var deployment =
        body(
            mvc.perform(
                    asTeacher(
                            post(ADMIN + "/provider-credentials/" + credentialId + "/deployments"),
                            c)
                        .content("{\"model_id\":\"claude-x\",\"slot\":2}"))
                .andExpect(status().isOk()));
    String id = deployment.path("id").asText();
    assertThat(deployment.path("state").asText()).isEqualTo("CANDIDATE");
    mvc.perform(asTeacher(get(ADMIN + "/evaluator-models"), c)).andExpect(status().isOk());

    // Sin haber respondido en el chat de prueba, el candidato no se puede activar.
    mvc.perform(asTeacher(post(ADMIN + "/evaluator-models/" + id + "/activate"), c))
        .andExpect(status().isConflict());
    mvc.perform(asTeacher(post(ADMIN + "/evaluator-models/" + id + "/select-for-calibration"), c))
        .andExpect(status().isOk());

    repository.markChatVerified(UUID.fromString(id));
    repository.recordUsage(UUID.fromString(id), "ADMIN_TEST", 10, 20);
    repository.recordUsage(UUID.fromString(id), "EVALUATION", 1, 2);
    mvc.perform(asTeacher(post(ADMIN + "/evaluator-models/" + id + "/activate"), c))
        .andExpect(status().isOk());

    assertThat(
            body(mvc.perform(asTeacher(get(ADMIN + "/evaluator-models/active"), c))
                    .andExpect(status().isOk()))
                .path("id")
                .asText())
        .isEqualTo(id);
    mvc.perform(asTeacher(get(ADMIN + "/evaluator-models/calibration-target"), c))
        .andExpect(status().isOk());
    var usage =
        body(
            mvc.perform(asTeacher(get(ADMIN + "/evaluator-models/" + id + "/usage"), c))
                .andExpect(status().isOk()));
    assertThat(usage.path("input_tokens").asLong()).isEqualTo(11);
    assertThat(usage.path("admin_tests").asLong()).isEqualTo(1);
    assertThat(usage.path("evaluations").asLong()).isEqualTo(1);

    mvc.perform(asTeacher(get(ADMIN + "/model-adapters"), c)).andExpect(status().isOk());
    mvc.perform(asTeacher(get("/api/llm/courses/" + c + "/model-deployments"), c))
        .andExpect(status().isOk());
    mvc.perform(asTeacher(delete(ADMIN + "/evaluator-models/" + id), c)).andExpect(status().isOk());
    mvc.perform(asTeacher(delete(ADMIN + "/provider-credentials/" + credentialId), c))
        .andExpect(status().isOk());
    // Una credencial deshabilitada no se puede volver a deshabilitar ni usar.
    mvc.perform(asTeacher(delete(ADMIN + "/provider-credentials/" + credentialId), c))
        .andExpect(status().isConflict());
    mvc.perform(
            asTeacher(post(ADMIN + "/provider-credentials/" + credentialId + "/deployments"), c)
                .content("{\"model_id\":\"otro\"}"))
        .andExpect(status().isConflict());
  }

  @Test
  void rejectsInvalidCredentialsAndUnknownModels() throws Exception {
    UUID c = UUID.randomUUID();
    // Sin apiKey el adaptador del SPI la rechaza (INVALID_CREDENTIAL).
    mvc.perform(
            asTeacher(post(ADMIN + "/provider-credentials"), c)
                .content("{\"provider_key\":\"gemini\",\"display_name\":\"g\",\"secrets\":{}}"))
        .andExpect(status().isUnprocessableEntity());
    // Un proveedor que no está instalado tampoco se puede dar de alta.
    mvc.perform(
            asTeacher(post(ADMIN + "/provider-credentials"), c)
                .content(
                    "{\"provider_key\":\"desconocido\",\"display_name\":\"x\",\"secrets\":{\"apiKey\":\"sk-test-1234567890\"}}"))
        .andExpect(status().isUnprocessableEntity());
    // baseUrl http (no loopback) es inválida para el adaptador OpenAI compatible.
    mvc.perform(
            asTeacher(post(ADMIN + "/provider-credentials"), c)
                .content(
                    "{\"provider_key\":\"openai-compatible\",\"display_name\":\"o\",\"configuration\":{\"baseUrl\":\"http://inseguro\"},\"secrets\":{\"apiKey\":\"sk-test-1234567890\"}}"))
        .andExpect(status().isUnprocessableEntity());
    mvc.perform(
            asTeacher(post(ADMIN + "/provider-credentials"), c)
                .content("{\"display_name\":\"sin proveedor\"}"))
        .andExpect(status().isBadRequest());
    mvc.perform(
            asTeacher(post(ADMIN + "/evaluator-models/" + UUID.randomUUID() + "/chat"), c)
                .content("{\"message\":\"hola\"}"))
        .andExpect(status().isNotFound());
    // Lo inexistente responde el mismo 404 que lo de otra organización, para no revelar cuál es.
    mvc.perform(asTeacher(post(ADMIN + "/evaluator-models/" + UUID.randomUUID() + "/activate"), c))
        .andExpect(status().isNotFound());
    mvc.perform(asTeacher(get(ADMIN + "/evaluator-models/" + UUID.randomUUID() + "/usage"), c))
        .andExpect(status().isNotFound());
    mvc.perform(get(ADMIN + "/provider-credentials")).andExpect(status().isUnauthorized());
  }
}
