package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseCalibrationPermissionPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.BundleFixtures;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationPermission;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.ResultActions;

/** Lo que pide el front simple de calibración, contra Postgres real: rúbrica a
 * mano, versión siguiente de una rúbrica, nombres y contenidos repetidos, y
 * casos de prueba nuevos para una rúbrica publicada. */
@TestPropertySource(properties = {
    "llm.evaluation.detailed-prompt.enabled=true",
    "llm.evaluation.detailed-prompt.poll-delay-ms=3600000"})
class CalibrationManualAndVersionsIT extends AbstractIntegrationIT {
  @MockitoBean CourseCalibrationPermissionPort calibrationPermissions;

  /** Courses no está levantado: el permiso de calibración se resuelve como ALLOWED. */
  @BeforeEach
  void allowCalibration() {
    lenient().when(calibrationPermissions.permissionOf(any())).thenReturn(CalibrationPermission.ALLOWED);
    seedCertifiedCalibrationTarget();
  }

  private void seedCertifiedCalibrationTarget() {
    var encrypted = crypto.encrypt("{}");
    UUID credentialId = UUID.randomUUID();
    jdbc.update("insert into llm.provider_credentials (id, provider_key, display_name, public_configuration,"
            + " encrypted_secrets, secret_nonce, secret_mask, created_by_user_id, state)"
            + " values (?, 'fake', ?, '{}'::jsonb, ?, ?, 'fake', ?, 'ACTIVE')",
        credentialId, "manual-versions-" + credentialId, encrypted.value(), encrypted.nonce(), TEACHER);
    jdbc.update("update llm.model_deployments set calibration_target=false where calibration_target");
    jdbc.update("insert into llm.model_deployments (id, credential_id, provider_key, adapter_version, model_id,"
            + " model_version, capabilities, evaluator_state, calibration_target) values (?, ?, 'fake', '1', ?,"
            + " 'provider-managed', cast(? as jsonb), 'CANDIDATE', true)",
        UUID.randomUUID(), credentialId, "manual-versions-model-" + credentialId,
        "{\"kind\":\"chat\",\"context_window_tokens\":131072,\"tokenizer_id\":\"utf8-codepoint/4\","
            + "\"snapshot_version\":\"deployment-capabilities/1\",\"signature\":\"sha256:" + "0".repeat(64)
            + "\",\"observed_at\":\"2026-10-22T05:30:00Z\"}");
  }

  private ResultActions post(UUID course, String path, String body) throws Exception {
    return mvc.perform(asHumanTeacher(
            org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(
                "/api/llm/courses/" + course + path), course)
        .header("Idempotency-Key", UUID.randomUUID().toString()).content(body));
  }

  private static String manual(String name, UUID base, ObjectNode bundle) {
    ObjectNode body = BundleFixtures.MAPPER.createObjectNode().put("origin", "MANUAL");
    if (name != null) {
      body.put("rubric_name", name);
    }
    if (base != null) {
      body.put("base_rubric_version_id", base.toString());
    }
    body.set("bundle", bundle);
    return body.toString();
  }

  private ResultActions confirm(UUID course, String body) throws Exception {
    return post(course, "/rubric-authoring/confirmations", body);
  }

  private int count(String sql, Object... args) {
    Integer total = jdbc.queryForObject(sql, Integer.class, args);
    return total == null ? 0 : total;
  }

  @Test
  void aManualRubricIsSavedWithoutPromptAndRepeatsAreRejected() throws Exception {
    UUID course = UUID.randomUUID();
    var created = body(confirm(course, manual("A mano", null, BundleFixtures.bundle(3)))
        .andExpect(status().isCreated()));
    UUID rubric = UUID.fromString(created.path("rubric_version_id").asText());
    assertThat(jdbc.queryForObject("select detailed_prompt from llm.rubric_version_v2 where id = ?", String.class,
        rubric)).isNull();
    assertThat(jdbc.queryForObject("select c.safe_metadata ->> 'origin' from llm.golden_set_cases c where"
        + " c.golden_set_version_id = ? limit 1", String.class,
        UUID.fromString(created.path("golden_set_version_id").asText()))).isEqualTo("MANUAL");

    var taken = body(confirm(course, manual("A mano", null, BundleFixtures.bundle(3)))
        .andExpect(status().isConflict()));
    assertThat(taken.path("code").asText()).isEqualTo("LLM_RUBRIC_NAME_TAKEN");

    var duplicate = body(confirm(course, manual("Otra", null, BundleFixtures.bundle(3)))
        .andExpect(status().isConflict()));
    assertThat(duplicate.path("code").asText()).isEqualTo("LLM_RUBRIC_DUPLICATE_CONTENT");
    assertThat(duplicate.toString()).contains(rubric.toString()).contains("A mano");

    ObjectNode otherLevels = BundleFixtures.bundle(3);
    ((ObjectNode) otherLevels.path("dimensions").get(0).path("levels").path("low")).put("behavior", "Otra cosa");
    confirm(course, manual("Otra", null, otherLevels)).andExpect(status().isCreated());
    assertThat(count("select count(*) from llm.rubric_families where course_id = ?", course)).isEqualTo(2);
  }

  @Test
  void aBaseVersionSavesTheNextVersionOfItsFamilyEvenUnchanged() throws Exception {
    UUID course = UUID.randomUUID();
    var first = body(confirm(course, manual("Familia", null, BundleFixtures.bundle(3)))
        .andExpect(status().isCreated()));
    UUID base = UUID.fromString(first.path("rubric_version_id").asText());

    var next = body(confirm(course, manual(null, base, BundleFixtures.bundle(3))).andExpect(status().isCreated()));

    UUID rubric = UUID.fromString(next.path("rubric_version_id").asText());
    assertThat(jdbc.queryForMap("select v.version_no, v.state::text as state, v.based_on_version_id, f.name"
        + " from llm.rubric_version_v2 v join llm.rubric_families f on f.id = v.family_id where v.id = ?", rubric))
        .containsEntry("version_no", 2).containsEntry("state", "PUBLISHED").containsEntry("based_on_version_id", base)
        .containsEntry("name", "Familia");
    assertThat(jdbc.queryForObject("select f.name from llm.golden_set_versions v join llm.golden_set_families f"
        + " on f.id = v.family_id where v.id = ?", String.class,
        UUID.fromString(next.path("golden_set_version_id").asText()))).isEqualTo("Familia · v2");
    assertThat(count("select count(*) from llm.rubric_families where course_id = ?", course)).isEqualTo(1);

    confirm(course, manual("Otro nombre", base, BundleFixtures.bundle(3))).andExpect(status().isUnprocessableEntity());
    confirm(course, manual(null, UUID.randomUUID(), BundleFixtures.bundle(3))).andExpect(status().isNotFound());
    confirm(UUID.randomUUID(), manual(null, base, BundleFixtures.bundle(3))).andExpect(status().isNotFound());
  }

  @Test
  void newTestCasesForAPublishedRubricAreCalibratedRightAway() throws Exception {
    UUID course = UUID.randomUUID();
    var rubric = body(confirm(course, manual("Con casos", null, BundleFixtures.bundle(3)))
        .andExpect(status().isCreated()));
    UUID pack = UUID.fromString(rubric.path("rubric_version_id").asText());
    ObjectNode body = BundleFixtures.MAPPER.createObjectNode().put("origin", "MANUAL").put("name", "Casos nuevos");
    body.set("golden_cases", BundleFixtures.bundle(4).get("golden_cases"));
    String cases = "/rubric-packs/" + pack + "/golden-set-confirmations";

    var created = body(post(course, cases, body.toString()).andExpect(status().isCreated()));

    UUID golden = UUID.fromString(created.path("golden_set_version_id").asText());
    assertThat(jdbc.queryForObject("select prepared_for_rubric_version_id from llm.golden_set_versions"
        + " where id = ?", UUID.class, golden)).isEqualTo(pack);
    assertThat(count("select count(*) from llm.golden_set_cases where golden_set_version_id = ?", golden))
        .isEqualTo(4);
    assertThat(jdbc.queryForObject("select golden_set_version_id from llm.calibration_runs where id = ?",
        UUID.class, UUID.fromString(created.path("calibration_run_id").asText()))).isEqualTo(golden);

    JsonNode taken = body(post(course, cases, body.toString()).andExpect(status().isConflict()));
    assertThat(taken.path("code").asText()).isEqualTo("LLM_GOLDEN_SET_NAME_TAKEN");

    body.put("name", "Otros casos");
    ((ObjectNode) body.path("golden_cases").get(0).path("reference_scores")).remove("claridad");
    JsonNode invalid = body(post(course, cases, body.toString()).andExpect(status().isUnprocessableEntity()));
    assertThat(invalid.path("code").asText()).isEqualTo("RUBRIC_BUNDLE_INVALID");
    post(course, "/rubric-packs/" + UUID.randomUUID() + "/golden-set-confirmations", body.toString())
        .andExpect(status().isNotFound());
    assertThat(count("select count(*) from llm.golden_set_families where course_id = ?", course)).isEqualTo(2);
  }
}
