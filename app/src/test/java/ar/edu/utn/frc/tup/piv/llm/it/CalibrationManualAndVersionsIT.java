package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.application.parameter.Par14Thresholds;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseCalibrationPermissionPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.BundleFixtures;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationRunRepository;
import ar.edu.utn.frc.tup.piv.llm.application.worker.CalibrationRunWorker;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationPermission;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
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
  @Autowired CalibrationRunWorker worker;
  @Autowired CalibrationRunRepository runs;
  @Autowired Par14Thresholds par14;

  /** Courses no está levantado: el permiso de calibración se resuelve como ALLOWED. */
  @BeforeEach
  void allowCalibration() {
    lenient().when(calibrationPermissions.permissionOf(any())).thenReturn(CalibrationPermission.ALLOWED);
    seedCertifiedCalibrationTarget();
  }

  private void seedCertifiedCalibrationTarget() {
    var encrypted = crypto.encrypt("{}");
    UUID credentialId = UUID.randomUUID();
    jdbc.update("insert into llm.provider_credentials (organization_id, id, provider_key, display_name, public_configuration,"
            + " encrypted_secrets, secret_nonce, secret_mask, created_by_user_id, state)"
            + " values ('a0000000-0000-4000-8000-000000000001'::uuid, ?, 'fake', ?, '{}'::jsonb, ?, ?, 'fake', ?, 'ACTIVE')",
        credentialId, "manual-versions-" + credentialId, encrypted.value(), encrypted.nonce(), TEACHER);
    jdbc.update("update llm.model_deployments set calibration_target=false where calibration_target");
    // The default model is the evaluator in use before the calibration target: park any left by another IT.
    jdbc.update("update llm.model_deployments set evaluator_state='CANDIDATE' where evaluator_state='ACTIVE'");
    jdbc.update("insert into llm.model_deployments (id, credential_id, provider_key, adapter_version, model_id,"
            + " model_version, capabilities, evaluator_state, calibration_target) values (?, ?, 'fake', '1', ?,"
            + " 'provider-managed', cast(? as jsonb), 'CANDIDATE', true)",
        UUID.randomUUID(), credentialId, "manual-versions-model-" + credentialId,
        "{\"kind\":\"chat\",\"context_window_tokens\":131072,\"tokenizer_id\":\"utf8-codepoint/4\","
            + "\"snapshot_version\":\"deployment-capabilities/1\",\"signature\":\"sha256:" + "0".repeat(64)
            + "\",\"observed_at\":\"2026-10-22T05:30:00Z\"}");
  }

  private ResultActions post(UUID course, String path, String body) throws Exception {
    return post(course, path, UUID.randomUUID().toString(), body);
  }

  private ResultActions post(UUID course, String path, String key, String body) throws Exception {
    return mvc.perform(asHumanTeacher(
            org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(
                "/api/llm/courses/" + course + path), course)
        .header("Idempotency-Key", key).content(body));
  }

  private static String newCases(String name, int count) {
    ObjectNode body = BundleFixtures.MAPPER.createObjectNode().put("origin", "MANUAL").put("name", name);
    body.set("golden_cases", BundleFixtures.bundle(count).get("golden_cases"));
    return body.toString();
  }

  private UUID published(UUID course, String name) throws Exception {
    var created = body(confirm(course, manual(name, null, BundleFixtures.bundle(3))).andExpect(status().isCreated()));
    return UUID.fromString(created.path("rubric_version_id").asText());
  }

  private static String changed(String name, UUID base) {
    ObjectNode bundle = BundleFixtures.bundle(3);
    ((ObjectNode) bundle.path("dimensions").get(0).path("levels").path("low")).put("behavior", "Cambiado");
    return manual(name, base, bundle);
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
  void aBaseVersionSavesTheNextVersionOfItsFamilyAndRejectsAnUnchangedOne() throws Exception {
    UUID course = UUID.randomUUID();
    var first = body(confirm(course, manual("Familia", null, BundleFixtures.bundle(3)))
        .andExpect(status().isCreated()));
    UUID base = UUID.fromString(first.path("rubric_version_id").asText());

    var next = body(confirm(course, changed(null, base)).andExpect(status().isCreated()));

    UUID rubric = UUID.fromString(next.path("rubric_version_id").asText());
    assertThat(jdbc.queryForMap("select v.version_no, v.state::text as state, v.based_on_version_id, f.name"
        + " from llm.rubric_version_v2 v join llm.rubric_families f on f.id = v.family_id where v.id = ?", rubric))
        .containsEntry("version_no", 2).containsEntry("state", "PUBLISHED").containsEntry("based_on_version_id", base)
        .containsEntry("name", "Familia");
    assertThat(jdbc.queryForObject("select f.name from llm.golden_set_versions v join llm.golden_set_families f"
        + " on f.id = v.family_id where v.id = ?", String.class,
        UUID.fromString(next.path("golden_set_version_id").asText()))).isEqualTo("Familia · v2");
    assertThat(count("select count(*) from llm.rubric_families where course_id = ?", course)).isEqualTo(1);

    confirm(course, changed("Otro nombre", base)).andExpect(status().isUnprocessableEntity());
    confirm(course, manual(null, UUID.randomUUID(), BundleFixtures.bundle(3))).andExpect(status().isNotFound());
    confirm(UUID.randomUUID(), manual(null, base, BundleFixtures.bundle(3))).andExpect(status().isNotFound());
    confirm(course, manual(null, base, BundleFixtures.bundle(3))).andExpect(status().isConflict());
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

  @Test
  void theSameKeyRepeatsTheCasesOnlyForTheSamePackAndEndpoint() throws Exception {
    UUID course = UUID.randomUUID();
    UUID pack = published(course, "Clave");
    ObjectNode otherLevels = BundleFixtures.bundle(3);
    ((ObjectNode) otherLevels.path("dimensions").get(0).path("levels").path("low")).put("behavior", "Otra cosa");
    var otherRubric = body(confirm(course, manual("Otra clave", null, otherLevels)).andExpect(status().isCreated()));
    UUID other = UUID.fromString(otherRubric.path("rubric_version_id").asText());
    String key = UUID.randomUUID().toString();
    String cases = "/rubric-packs/" + pack + "/golden-set-confirmations";

    var first = body(post(course, cases, key, newCases("Repetibles", 3)).andExpect(status().isCreated()));
    var again = body(post(course, cases, key, newCases("Repetibles", 3)).andExpect(status().isCreated()));

    assertThat(again.path("golden_set_version_id")).isEqualTo(first.path("golden_set_version_id"));
    assertThat(again.path("calibration_run_id")).isEqualTo(first.path("calibration_run_id"));
    assertThat(count("select count(*) from llm.golden_set_families where course_id = ? and name = 'Repetibles'", course))
        .isEqualTo(1);

    JsonNode otherPack = body(post(course, "/rubric-packs/" + other + "/golden-set-confirmations", key,
        newCases("Repetibles", 3)).andExpect(status().isConflict()));
    assertThat(otherPack.path("code").asText()).isEqualTo("LLM_IDEMPOTENCY_KEY_REUSED");
    JsonNode otherEndpoint = body(post(course, "/rubric-authoring/confirmations", key,
        manual("Con otra clave", null, BundleFixtures.bundle(3))).andExpect(status().isConflict()));
    assertThat(otherEndpoint.path("code").asText()).isEqualTo("LLM_IDEMPOTENCY_KEY_REUSED");
  }

  @Test
  void aKeyOfABundleCannotBeReusedForNewCases() throws Exception {
    UUID course = UUID.randomUUID();
    String key = UUID.randomUUID().toString();
    var created = body(post(course, "/rubric-authoring/confirmations", key,
        manual("Bundle", null, BundleFixtures.bundle(3))).andExpect(status().isCreated()));
    String cases = "/rubric-packs/" + created.path("rubric_version_id").asText() + "/golden-set-confirmations";

    JsonNode reused = body(post(course, cases, key, newCases("Otros", 3)).andExpect(status().isConflict()));

    assertThat(reused.path("code").asText()).isEqualTo("LLM_IDEMPOTENCY_KEY_REUSED");
  }

  @Test
  void aMalformedKeyIsRejectedBeforeCreatingAnything() throws Exception {
    UUID course = UUID.randomUUID();
    UUID pack = published(course, "Clave rota");

    post(course, "/rubric-packs/" + pack + "/golden-set-confirmations", "no-es-uuid", newCases("Rotos", 3))
        .andExpect(status().isUnprocessableEntity());

    assertThat(count("select count(*) from llm.golden_set_families where course_id = ? and name = 'Rotos'", course))
        .isZero();
  }

  @Test
  void theNameIndexOfARubricPackAnswersConflict() throws Exception {
    UUID course = UUID.randomUUID();
    String pack = "{\"name\":\"Repetido\",\"dimensions\":[]}";
    post(course, "/rubric-packs", pack).andExpect(status().isCreated());

    JsonNode taken = body(post(course, "/rubric-packs", pack).andExpect(status().isConflict()));

    assertThat(taken.path("code").asText()).isEqualTo("LLM_RUBRIC_NAME_TAKEN");
  }

  @Test
  void theNextVersionInheritsTheTeacherPromptButNotTheApprovedDetailedOne() throws Exception {
    UUID course = UUID.randomUUID();
    ObjectNode withPrompt = (ObjectNode) BundleFixtures.MAPPER.readTree(manual("Con prompt", null,
        BundleFixtures.bundle(3)));
    withPrompt.put("user_prompt", "Evaluá con criterio estricto.");
    var first = body(confirm(course, withPrompt.toString()).andExpect(status().isCreated()));
    UUID base = UUID.fromString(first.path("rubric_version_id").asText());
    assertThat(jdbc.queryForObject("select detailed_prompt from llm.rubric_version_v2 where id = ?", String.class,
        base)).isNotNull();

    var next = body(confirm(course, changed(null, base)).andExpect(status().isCreated()));

    // Hereda el prompt del docente; el detallado aprobado describe la versión anterior y se aprueba de nuevo.
    UUID nextId = UUID.fromString(next.path("rubric_version_id").asText());
    assertThat(jdbc.queryForObject("select user_prompt from llm.rubric_version_v2 where id = ?", String.class,
        nextId)).isEqualTo(jdbc.queryForObject("select user_prompt from llm.rubric_version_v2 where id = ?",
            String.class, base));
    assertThat(jdbc.queryForObject("select detailed_prompt from llm.rubric_version_v2 where id = ?", String.class,
        nextId)).isNull();
  }

  @Test
  void aNextVersionFromAnOlderBaseDoesNotUndoARename() throws Exception {
    UUID course = UUID.randomUUID();
    UUID base = published(course, "Original");
    UUID family = jdbc.queryForObject("select family_id from llm.rubric_version_v2 where id = ?", UUID.class, base);
    jdbc.update("update llm.rubric_families set name = 'Renombrada' where id = ?", family);

    var next = body(confirm(course, changed(null, base)).andExpect(status().isCreated()));

    assertThat(jdbc.queryForObject("select name from llm.rubric_families where id = ?", String.class, family))
        .isEqualTo("Renombrada");
    assertThat(jdbc.queryForObject("select name from llm.rubric_version_v2 where id = ?", String.class,
        UUID.fromString(next.path("rubric_version_id").asText()))).isEqualTo("Renombrada");
    assertThat(jdbc.queryForObject("select f.name from llm.golden_set_versions v join llm.golden_set_families f"
        + " on f.id = v.family_id where v.id = ?", String.class,
        UUID.fromString(next.path("golden_set_version_id").asText()))).isEqualTo("Renombrada · v2");
  }

  @Test
  void aNameFreedByARenameIsAvailableForANewRubricAndStaysTakenWhileInUse() throws Exception {
    UUID course = UUID.randomUUID();
    var first = body(confirm(course, manual("Original", null, BundleFixtures.bundle(3)))
        .andExpect(status().isCreated()));
    UUID base = UUID.fromString(first.path("rubric_version_id").asText());
    UUID goldenSet = UUID.fromString(first.path("golden_set_version_id").asText());
    UUID family = jdbc.queryForObject("select family_id from llm.rubric_version_v2 where id = ?", UUID.class, base);
    jdbc.update("update llm.rubric_families set name = 'Renombrada' where id = ?", family);
    jdbc.update("update llm.golden_set_families set name = 'Renombrada · golden' where id ="
        + " (select family_id from llm.golden_set_versions where id = ?)", goldenSet);

    // La versión vieja todavía dice «Original»; la familia ya no. El nombre está libre.
    // Mismas claves (los casos dorados las usan), pero otra conducta en un nivel: contenido distinto.
    ObjectNode otra = BundleFixtures.bundle(3);
    ((ObjectNode) otra.get("dimensions").get(0).get("levels").get("low")).put("behavior", "Otra conducta");
    confirm(course, manual("Original", null, otra)).andExpect(status().isCreated());

    // El nombre vigente de la familia sigue tomado (se valida antes que el contenido).
    confirm(course, manual("Renombrada", null, otra)).andExpect(status().isConflict());
  }

  /** Sin prompt detallado y con user_prompt vacío, el modelo igual evalúa los casos y se calculan las métricas. El
   * fake no acierta los puntajes de esta rúbrica: PAR14_NOT_MET prueba que la corrida llegó a medirse. */
  @Test
  void aManualRubricWithoutPromptIsEvaluatedToTheEnd() throws Exception {
    var limits = BundleFixtures.MAPPER.createObjectNode().put("average", 3.5).put("dimension", 8);
    par14.update(null, limits, System.currentTimeMillis());
    par14.update(TestOrganization.ID, limits, System.currentTimeMillis());
    jdbc.update("delete from llm.gateway_budget_policies where function_key = 'EVALUATOR'");
    jdbc.update("insert into llm.gateway_budget_policies (organization_id, policy_id, function_key, period_kind, max_calls, max_tokens,"
        + " max_cost_usd, reason) values ('a0000000-0000-4000-8000-000000000001'::uuid, ?, 'EVALUATOR', 'UTC_DAY', 100000, 100000000, 100000.0, 'Calibration IT')",
        UUID.randomUUID());
    jdbc.update("update llm.model_deployments set model_id = ? where calibration_target", "fake-evaluator-valid");
    var queued = runs.claimNextQueued();
    while (queued.isPresent()) {
      runs.fail(queued.orElseThrow().id(), "TEST_DRAINED", "Fila residual de otro IT");
      queued = runs.claimNextQueued();
    }
    UUID course = UUID.randomUUID();
    var created = body(confirm(course, manual("Hasta el final", null, BundleFixtures.bundle(3)))
        .andExpect(status().isCreated()));

    worker.dispatch();

    var run = jdbc.queryForMap("select failure_code, mae_final, effective_prompt from llm.calibration_runs where id = ?",
        UUID.fromString(created.path("calibration_run_id").asText()));
    assertThat(run).containsEntry("failure_code", "PAR14_NOT_MET").containsEntry("effective_prompt", "");
    assertThat(run.get("mae_final")).isNotNull();
  }
}
