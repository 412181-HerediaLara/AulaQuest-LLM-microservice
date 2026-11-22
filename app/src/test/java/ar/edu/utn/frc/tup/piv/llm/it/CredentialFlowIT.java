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
    // Ningún curso tiene todavía una calibración activa con este modelo.
    var calibrated =
        body(
            mvc.perform(asTeacher(get(ADMIN + "/evaluator-models/" + id + "/calibrated-courses"), c))
                .andExpect(status().isOk()));
    assertThat(calibrated.path("courses").asLong()).isZero();
    // Un curso cuya calibración activa corrió con ese proveedor y modelo lo cuenta.
    activateCalibrationWith(UUID.fromString(id), credentialId);
    assertThat(
            body(
                    mvc.perform(
                            asTeacher(get(ADMIN + "/evaluator-models/" + id + "/calibrated-courses"), c))
                        .andExpect(status().isOk()))
                .path("courses")
                .asLong())
        .isEqualTo(1);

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
    mvc.perform(
            asTeacher(
                get(ADMIN + "/evaluator-models/" + UUID.randomUUID() + "/calibrated-courses"), c))
        .andExpect(status().isNotFound());
    mvc.perform(get(ADMIN + "/provider-credentials")).andExpect(status().isUnauthorized());
  }

  private void activateCalibrationWith(UUID deployment, String credentialId) {
    UUID user = UUID.randomUUID();
    UUID course = UUID.randomUUID();
    UUID organization =
        jdbc.queryForObject(
            "select organization_id from llm.provider_credentials where id = ?::uuid",
            UUID.class,
            credentialId);
    UUID rubricFamily = UUID.randomUUID();
    UUID rubric = UUID.randomUUID();
    jdbc.update(
        "insert into llm.rubric_families (id, scope, course_id, name, created_by_user_id,"
            + " organization_id) values (?, 'COURSE', ?, ?, ?, ?)",
        rubricFamily, course, "RF-" + rubricFamily, user, organization);
    jdbc.update(
        "insert into llm.rubric_version_v2 (id, family_id, version_no, name, rubric_kind,"
            + " created_by_user_id) values (?, ?, 1, 'Rúbrica', 'MODULAR_CUSTOM', ?)",
        rubric, rubricFamily, user);
    jdbc.update(
        "insert into llm.rubric_custom_dimensions (rubric_version_id, dimension_key, label,"
            + " criterion, weight, anchors) values (?, 'design', 'Diseño', 'criterio', 100,"
            + " '{}'::jsonb)",
        rubric);
    jdbc.update(
        "update llm.rubric_version_v2 set state = 'PUBLISHED', published_at = now() where id = ?",
        rubric);
    UUID goldenFamily = UUID.randomUUID();
    UUID golden = UUID.randomUUID();
    jdbc.update(
        "insert into llm.golden_set_families (id, scope, course_id, name, created_by_user_id,"
            + " organization_id) values (?, 'COURSE', ?, ?, ?, ?)",
        goldenFamily, course, "GF-" + goldenFamily, user, organization);
    jdbc.update(
        "insert into llm.golden_set_versions (id, family_id, version_no, state, created_by_user_id,"
            + " published_at) values (?, ?, 1, 'PUBLISHED', ?, now())",
        golden, goldenFamily, user);
    UUID run = UUID.randomUUID();
    jdbc.update(
        "insert into llm.calibration_runs (id, course_id, rubric_version_id,"
            + " golden_set_version_id, model_deployment_id, state, reason, created_by_user_id,"
            + " finished_at, organization_id) values (?, ?, ?, ?, ?, 'PASSED', 'MANUAL', ?, now(), ?)",
        run, course, rubric, golden, deployment, user, organization);
    jdbc.update(
        "insert into llm.active_calibrations (course_id, calibration_run_id,"
            + " activated_by_user_id, deployment_provider, deployment_model)"
            + " values (?, ?, ?, 'fake', 'claude-x')",
        course, run, user);
  }
}
