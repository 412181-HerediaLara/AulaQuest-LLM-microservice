package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationAutoActivationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseCalibrationPermissionPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseGoldenSetService;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationPermission;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/**
 * Calibración desde el borrador contra Postgres real: lanzar publica la rúbrica y el golden set del borrador sin
 * expirar la calibración vigente; la nueva reemplaza a la vigente solo al activarse; publicar un pack avisa
 * recalibración sin expirar; bundles sin los tres niveles, 422; misma clave con otro cuerpo, 409; ruta admin del bundle.
 */
class CalibrationLaunchRecalibrationIT extends AbstractIntegrationIT {
  private static final String COURSES = "/api/llm/courses/";
  private static final String ADMIN_BUNDLES = "/api/llm/admin/rubric-authoring/calibration-bundles";
  private static final String KEY_REUSED = "LLM_IDEMPOTENCY_KEY_REUSED";

  @MockitoBean CourseCalibrationPermissionPort calibrationPermissions;
  @Autowired CourseGoldenSetService goldenSets;
  @Autowired CalibrationAutoActivationPort activation;

  /** El permiso de calibración se resuelve como ALLOWED: el curso no está levantado en el IT. */
  @BeforeEach
  void allowCalibration() {
    lenient().when(calibrationPermissions.permissionOf(any())).thenReturn(CalibrationPermission.ALLOWED);
  }

  @Test
  void launchingFromTheDraftPublishesItsVersionsAndKeepsTheActiveCalibrationUntilTheNewRunActivates() throws Exception {
    UUID course = UUID.randomUUID();
    seedCertifiedCalibrationTarget();
    var created = body(create(course, UUID.randomUUID(), courseV2("Lanzamiento sin expirar")).andExpect(status().isCreated()));
    UUID draft = UUID.fromString(created.path("draft_id").asText());
    UUID rubric = UUID.fromString(created.path("rubric_version_id").asText());
    UUID golden = UUID.fromString(created.path("golden_set_version_id").asText());
    UUID active = seedActiveCalibration(course, null, null);

    var run = body(launch(course, draft).andExpect(status().isAccepted()));

    assertThat(run.path("rubric_version_id").asText()).isEqualTo(rubric.toString());
    assertThat(stateOf("llm.rubric_version_v2", rubric)).isEqualTo("PUBLISHED");
    assertThat(stateOf("llm.golden_set_versions", golden)).isEqualTo("PUBLISHED");
    assertThat(activeRunOf(course)).isEqualTo(active);
    assertThat(stateOf("llm.calibration_runs", active)).isEqualTo("PASSED");
    UUID newRun = UUID.fromString(run.path("id").asText());
    assertThat(stateOf("llm.calibration_runs", newRun)).isNotEqualTo("PASSED");

    // La corrida nueva aprueba y se activa sola: recién entonces reemplaza a la vigente.
    jdbc.update("update llm.calibration_runs set state = 'PASSED', finished_at = now() where id = ?", newRun);
    assertThat(activation.activateIfCurrent(course, newRun)).isTrue();
    assertThat(activeRunOf(course)).isEqualTo(newRun);
    assertThat(stateOf("llm.calibration_runs", active)).isEqualTo("PASSED");
  }

  @Test
  void aNewRunThatFailsLeavesTheActiveCalibrationInPlace() throws Exception {
    UUID course = UUID.randomUUID();
    seedCertifiedCalibrationTarget();
    var created = body(create(course, UUID.randomUUID(), courseV2("Corrida que falla")).andExpect(status().isCreated()));
    UUID draft = UUID.fromString(created.path("draft_id").asText());
    UUID active = seedActiveCalibration(course, null, null);
    var run = body(launch(course, draft).andExpect(status().isAccepted()));
    UUID newRun = UUID.fromString(run.path("id").asText());

    jdbc.update("update llm.calibration_runs set state = 'FAILED', finished_at = now() where id = ?", newRun);

    assertThat(activeRunOf(course)).isEqualTo(active);
    assertThat(stateOf("llm.calibration_runs", active)).isEqualTo("PASSED");
  }

  @Test
  void publishingAPackUsedByTheActiveCalibrationAsksForRecalibrationWithoutExpiringIt() throws Exception {
    UUID course = UUID.randomUUID();
    seedCertifiedCalibrationTarget();
    var created = body(create(course, UUID.randomUUID(), courseV2("Pack con recalibración")).andExpect(status().isCreated()));
    UUID rubric = UUID.fromString(created.path("rubric_version_id").asText());
    UUID golden = UUID.fromString(created.path("golden_set_version_id").asText());
    var actor = new CallerIdentity("bff", TEACHER, null, null, true);
    goldenSets.publish(course, golden, actor);
    UUID active = seedActiveCalibration(course, rubric, golden);

    var published = body(mvc.perform(asHumanTeacher(post(COURSES + course + "/rubric-packs/" + rubric + "/publish"), course)
            .content("{\"golden_set_version_id\":\"" + golden + "\"}"))
        .andExpect(status().isOk()));

    assertThat(published.path("recalibration_required").asBoolean()).isTrue();
    assertThat(published.path("message").asText()).contains("recalibr");
    assertThat(published.path("state").asText()).isEqualTo("PUBLISHED");
    assertThat(activeRunOf(course)).isEqualTo(active);
    assertThat(stateOf("llm.calibration_runs", active)).isEqualTo("PASSED");
  }

  @Test
  void aBundleWithoutLevelsIsRejectedWithA422AndNothingCanBeLaunched() throws Exception {
    UUID course = UUID.randomUUID();
    seedCertifiedCalibrationTarget();
    ObjectNode root = courseV2("Sin niveles");
    for (JsonNode dimension : root.get("dimensions")) {
      ((ObjectNode) dimension).remove("levels");
    }

    var validation = body(mvc.perform(asHumanTeacher(post(COURSES + course + "/calibration-bundles:validate"), course)
        .content(root.toString())).andExpect(status().isOk()));
    assertThat(validation.path("valid").asBoolean()).isFalse();

    var rejected = body(create(course, UUID.randomUUID(), root).andExpect(status().isUnprocessableEntity()));
    assertThat(rejected.toString()).contains("RUBRIC_BUNDLE_INVALID");
    assertThat(jdbc.queryForObject("select count(*) from llm.calibration_drafts where course_id = ?", Integer.class,
        course)).isZero();
  }

  @Test
  void theSameIdempotencyKeyWithAnotherBodyIsA409AndCreatesNothingNew() throws Exception {
    UUID course = UUID.randomUUID();
    UUID key = UUID.randomUUID();
    body(create(course, key, courseV2("Clave repetida")).andExpect(status().isCreated()));

    var conflict = body(create(course, key, courseV2("Clave repetida otra")).andExpect(status().isConflict()));

    assertThat(conflict.toString()).contains(KEY_REUSED);
    assertThat(count("select count(*) from llm.calibration_drafts where course_id = ?", course)).isEqualTo(1);
  }

  @Test
  void theAdminCreatesAnInstitutionalTemplateAndAPlatformGoldenSetInDraftWithoutCalibrating() throws Exception {
    ObjectNode bundle = courseV2("Plantilla admin " + UUID.randomUUID());
    int runsBefore = count("select count(*) from llm.calibration_runs");

    var created = body(mvc.perform(asHumanAdmin(post(ADMIN_BUNDLES)).content(bundle.toString()))
        .andExpect(status().isCreated()));

    UUID template = UUID.fromString(created.path("rubric_template_id").asText());
    UUID golden = UUID.fromString(created.path("golden_set_id").asText());
    assertThat(stateOf("llm.rubric_version_v2", template)).isEqualTo("DRAFT");
    assertThat(stateOf("llm.golden_set_versions", golden)).isEqualTo("DRAFT");
    assertThat(count("select count(*) from llm.calibration_runs")).isEqualTo(runsBefore);
  }

  @Test
  void theAdminValidationAnswers200AndTheAdminCreationWith422WhenTheBundleIsBroken() throws Exception {
    ObjectNode broken = courseV2("Admin roto " + UUID.randomUUID());
    broken.put("schema_version", 9);

    var validation = body(mvc.perform(asHumanAdmin(post(ADMIN_BUNDLES + ":validate")).content(broken.toString()))
        .andExpect(status().isOk()));
    assertThat(validation.path("valid").asBoolean()).isFalse();

    var rejected = body(mvc.perform(asHumanAdmin(post(ADMIN_BUNDLES)).content(broken.toString()))
        .andExpect(status().isUnprocessableEntity()));
    assertThat(rejected.toString()).contains("RUBRIC_BUNDLE_INVALID");
  }

  @Test
  void aTeacherWithoutAdminRoleGetsForbiddenOnTheAdminBundleRoute() throws Exception {
    mvc.perform(humanTeacher(post(ADMIN_BUNDLES))
        .content(courseV2("Admin ajeno " + UUID.randomUUID()).toString()))
        .andExpect(status().isForbidden());
  }

  private org.springframework.test.web.servlet.ResultActions create(UUID course, UUID key, Object bundle)
      throws Exception {
    return mvc.perform(asHumanTeacher(post(COURSES + course + "/calibration-bundles"), course)
        .header("Idempotency-Key", key.toString()).header("X-Request-Id", "req-" + key)
        .content(json.writeValueAsString(bundle)));
  }

  private org.springframework.test.web.servlet.ResultActions launch(UUID course, UUID draft) throws Exception {
    return mvc.perform(asHumanTeacher(post(COURSES + course + "/calibration-drafts/" + draft + "/runs"), course)
        .header("Idempotency-Key", UUID.randomUUID().toString()).header("X-Request-Id", "req-launch-" + draft));
  }

  /** Bundle v2 del curso con la skill de catálogo quitada: solo skill en línea, para no depender del catálogo. */
  private ObjectNode courseV2(String name) throws IOException {
    ObjectNode root = (ObjectNode) json.readTree(
        CalibrationLaunchRecalibrationIT.class.getResourceAsStream("/bundle/rubric-bundle-v2-course.json"));
    root.set("skills", json.createArrayNode().add(json.createObjectNode()
        .put("name", name).put("markdown", "# Tono\n\nRespondé con preguntas guía.")));
    ((ObjectNode) root.get("context")).put("rubric_name", name);
    return root;
  }

  private String stateOf(String table, UUID id) {
    return jdbc.queryForObject("select state::text from " + table + " where id = ?", String.class, id);
  }

  private UUID activeRunOf(UUID course) {
    return jdbc.queryForObject("select calibration_run_id from llm.active_calibrations where course_id = ?",
        UUID.class, course);
  }

  private int count(String sql, Object... args) {
    Integer total = jdbc.queryForObject(sql, Integer.class, args);
    return total == null ? 0 : total;
  }

  /** Deja al curso con una corrida PASSED activa. Con {@code null} crea su propia rúbrica o golden set publicados;
   * con un id usa esa versión, para que la calibración vigente use la rúbrica o el golden set que se publica.
   * @return id de la corrida activa */
  private UUID seedActiveCalibration(UUID courseId, UUID rubricId, UUID goldenId) {
    UUID adapterId = UUID.randomUUID();
    UUID depId = UUID.randomUUID();
    UUID rubricFamilyId = UUID.randomUUID();
    UUID goldenFamilyId = UUID.randomUUID();
    UUID runId = UUID.randomUUID();
    UUID rubricVersion = rubricId;
    UUID goldenVersion = goldenId;
    jdbc.update("insert into llm.model_adapters (id, provider, created_by_user_id) values (?,?,?)",
        adapterId, "launch-" + adapterId, TEACHER);
    jdbc.update("insert into llm.model_deployments (id, adapter_id, model_id, model_version, provider_key)"
        + " values (?, ?, 'launch-model', 'v1', 'fake')", depId, adapterId);
    jdbc.update("insert into llm.rubric_families (id, scope, name, created_by_user_id, organization_id)"
        + " values (?, 'PLATFORM', ?, ?, 'a0000000-0000-4000-8000-000000000001')",
        rubricFamilyId, "launch-rubric-" + rubricFamilyId, TEACHER);
    if (rubricVersion == null) {
      rubricVersion = UUID.randomUUID();
      jdbc.update("insert into llm.rubric_version_v2 (id, family_id, version_no, state, created_by_user_id, name,"
          + " published_at) values (?,?,1,'PUBLISHED',?,?,now())", rubricVersion, rubricFamilyId, TEACHER,
          "Rúbrica vigente " + rubricVersion);
    }
    jdbc.update("insert into llm.golden_set_families (id, scope, name, next_version, created_by_user_id, organization_id)"
        + " values (?, 'PLATFORM', ?, 1, ?, 'a0000000-0000-4000-8000-000000000001')",
        goldenFamilyId, "launch-golden-" + goldenFamilyId, TEACHER);
    if (goldenVersion == null) {
      goldenVersion = UUID.randomUUID();
      jdbc.update("insert into llm.golden_set_versions (id, family_id, version_no, state, created_by_user_id,"
          + " published_at) values (?,?,1,'PUBLISHED',?,now())", goldenVersion, goldenFamilyId, TEACHER);
    }
    jdbc.update("insert into llm.calibration_runs (id, course_id, rubric_version_id, golden_set_version_id,"
        + " model_deployment_id, state, reason, created_by_user_id, finished_at) values (?,?,?,?,?,'PASSED','MANUAL',?,now())",
        runId, courseId, rubricVersion, goldenVersion, depId, TEACHER);
    jdbc.update("insert into llm.active_calibrations (course_id, calibration_run_id, activated_by_user_id)"
        + " values (?,?,?)", courseId, runId, TEACHER);
    return runId;
  }

  private void seedCertifiedCalibrationTarget() {
    var encrypted = crypto.encrypt("{}");
    UUID credentialId = UUID.randomUUID();
    jdbc.update("insert into llm.provider_credentials (organization_id, id, provider_key, display_name, public_configuration,"
            + " encrypted_secrets, secret_nonce, secret_mask, created_by_user_id, state)"
            + " values ('a0000000-0000-4000-8000-000000000001'::uuid, ?, 'fake', ?, '{}'::jsonb, ?, ?, 'fake', ?, 'ACTIVE')",
        credentialId, "launch-" + credentialId, encrypted.value(), encrypted.nonce(), TEACHER);
    jdbc.update("update llm.model_deployments set calibration_target=false where calibration_target");
    jdbc.update("insert into llm.model_deployments (id, credential_id, provider_key, adapter_version, model_id,"
            + " model_version, capabilities, evaluator_state, calibration_target) values (?, ?, 'fake', '1', ?,"
            + " 'provider-managed', cast(? as jsonb), 'CANDIDATE', true)",
        UUID.randomUUID(), credentialId, "launch-model-" + credentialId,
        "{\"kind\":\"chat\",\"context_window_tokens\":131072,\"tokenizer_id\":\"utf8-codepoint/4\","
            + "\"snapshot_version\":\"deployment-capabilities/1\",\"signature\":\"sha256:" + "0".repeat(64)
            + "\",\"observed_at\":\"2026-10-22T05:30:00Z\"}");
  }
}
