package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationRunRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseCalibrationPermissionPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.BundleFixtures;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationPermission;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** Armado simplificado de rúbrica contra Postgres real: modo C de ida y vuelta,
 * confirmación que publica todo y encola la calibración, idempotencia y
 * rollback total si la calibración no se puede lanzar. */
@TestPropertySource(properties = {
    "llm.evaluation.detailed-prompt.enabled=true",
    "llm.evaluation.detailed-prompt.poll-delay-ms=3600000"})
class RubricAuthoringConfirmationIT extends AbstractIntegrationIT {
  private static final String DIMS = """
      [{"key":"autonomia","name":"Autonomía","weight":60,"description":"Razona antes de pedir"},
       {"key":"claridad","name":"Claridad","weight":40,"description":"Explica con claridad"}]""";

  @MockitoBean CourseCalibrationPermissionPort calibrationPermissions;
  @Autowired CalibrationRunRepository runs;

  /** Courses no está levantado: el permiso de calibración se resuelve como ALLOWED. */
  @BeforeEach
  void allowCalibration() {
    lenient().when(calibrationPermissions.permissionOf(any())).thenReturn(CalibrationPermission.ALLOWED);
  }

  private String path(UUID course, String tail) {
    return "/api/llm/courses/" + course + "/rubric-authoring/" + tail;
  }

  private String confirmation(String origin, JsonNode bundle) {
    ObjectNode body = json.createObjectNode();
    body.put("origin", origin).put("rubric_name", "Rúbrica asistida").put("user_prompt", "Evaluá la autonomía.");
    body.set("bundle", bundle);
    return body.toString();
  }

  private org.springframework.test.web.servlet.ResultActions confirm(UUID course, UUID key, String body)
      throws Exception {
    return mvc.perform(asHumanTeacher(post(path(course, "confirmations")), course)
        .header("Idempotency-Key", key.toString()).header("X-Request-Id", "req-" + key).content(body));
  }

  private void seedCertifiedCalibrationTarget() {
    var encrypted = crypto.encrypt("{}");
    UUID credentialId = UUID.randomUUID();
    jdbc.update("insert into llm.provider_credentials (organization_id, id, provider_key, display_name, public_configuration,"
            + " encrypted_secrets, secret_nonce, secret_mask, created_by_user_id, state)"
            + " values ('a0000000-0000-4000-8000-000000000001'::uuid, ?, 'fake', ?, '{}'::jsonb, ?, ?, 'fake', ?, 'ACTIVE')",
        credentialId, "rubric-authoring-" + credentialId, encrypted.value(), encrypted.nonce(), TEACHER);
    jdbc.update("update llm.model_deployments set calibration_target=false where calibration_target");
    jdbc.update("insert into llm.model_deployments (id, credential_id, provider_key, adapter_version, model_id,"
            + " model_version, capabilities, evaluator_state, calibration_target) values (?, ?, 'fake', '1', ?,"
            + " 'provider-managed', cast(? as jsonb), 'CANDIDATE', true)",
        UUID.randomUUID(), credentialId, "rubric-authoring-model-" + credentialId,
        "{\"kind\":\"chat\",\"context_window_tokens\":131072,\"tokenizer_id\":\"utf8-codepoint/4\","
            + "\"snapshot_version\":\"deployment-capabilities/1\",\"signature\":\"sha256:" + "0".repeat(64)
            + "\",\"observed_at\":\"2026-10-22T05:30:00Z\"}");
  }

  private int count(String sql, Object... args) {
    Integer total = jdbc.queryForObject(sql, Integer.class, args);
    return total == null ? 0 : total;
  }

  @Test
  void theExternalModeGoesAndComesBackWithoutSavingAnything() throws Exception {
    UUID course = UUID.randomUUID();
    var preview = body(mvc.perform(asHumanTeacher(post(path(course, "prompt-previews")), course)
        .content("{\"dimensions\":" + DIMS + "}")).andExpect(status().isOk()));
    assertThat(preview.path("user_prompt").asText()).contains("Autonomía");

    var template = body(mvc.perform(asHumanTeacher(post(path(course, "external-templates")), course)
        .content("{\"dimensions\":" + DIMS + ",\"user_prompt\":\"Evaluá\",\"case_count\":3}"))
        .andExpect(status().isOk()));
    assertThat(template.path("json_template").path("golden_cases")).hasSize(3);

    ObjectNode pasted = json.createObjectNode();
    pasted.set("dimensions", json.readTree(DIMS));
    pasted.put("pasted_text", BundleFixtures.bundle(3).toString());
    var validation = body(mvc.perform(asHumanTeacher(post(path(course, "external-validations")), course)
        .content(pasted.toString())).andExpect(status().isOk()));
    assertThat(validation.path("valid").asBoolean()).isTrue();
    assertThat(validation.path("bundle").path("provenance").path("origin").asText()).isEqualTo("EXTERNAL_AI");
    assertThat(count("select count(*) from llm.rubric_families where course_id = ?", course)).isZero();

    mvc.perform(asHumanTeacher(post(path(course, "prompt-previews")), course)
        .content("{\"dimensions\":[{\"key\":\"a\",\"name\":\"A\",\"weight\":50,\"description\":\"d\"}]}"))
        .andExpect(status().isUnprocessableEntity());
  }

  @Test
  void confirmingPublishesEverythingQueuesTheRunAndRepeatsIdempotently() throws Exception {
    seedCertifiedCalibrationTarget();
    UUID course = UUID.randomUUID();
    UUID key = UUID.randomUUID();
    String body = confirmation("EXTERNAL_AI", BundleFixtures.bundle(3));

    var created = body(confirm(course, key, body).andExpect(status().isCreated()));

    UUID rubric = UUID.fromString(created.path("rubric_version_id").asText());
    UUID golden = UUID.fromString(created.path("golden_set_version_id").asText());
    UUID run = UUID.fromString(created.path("calibration_run_id").asText());
    assertThat(jdbc.queryForObject("select state::text from llm.rubric_version_v2 where id = ?", String.class,
        rubric)).isEqualTo("PUBLISHED");
    assertThat(jdbc.queryForObject("select detailed_prompt from llm.rubric_version_v2 where id = ?", String.class,
        rubric)).isEqualTo("Evaluá la autonomía.");
    assertThat(jdbc.queryForObject("select state::text from llm.golden_set_versions where id = ?", String.class,
        golden)).isEqualTo("PUBLISHED");
    assertThat(count("select count(*) from llm.golden_set_cases where golden_set_version_id = ?", golden))
        .isEqualTo(3);
    assertThat(jdbc.queryForObject("select prepared_for_rubric_version_id from llm.golden_set_versions"
        + " where id = ?", UUID.class, golden)).isEqualTo(rubric);
    assertThat(jdbc.queryForObject("select idempotency_key from llm.calibration_runs where id = ?", UUID.class,
        run)).isEqualTo(key);
    // Como "Lanzar calibración": un grupo de estabilidad de 3 corridas, visible en el historial.
    UUID group = jdbc.queryForObject("select stability_group_id from llm.calibration_runs where id = ?",
        UUID.class, run);
    assertThat(group).isNotNull();
    assertThat(count("select count(*) from llm.calibration_runs where stability_group_id = ?"
        + " and calibration_seed is not null", group)).isEqualTo(3);
    var history = body(mvc.perform(asHumanTeacher(
        get("/api/llm/courses/" + course + "/calibrations/stability-groups"), course))
        .andExpect(status().isOk()));
    assertThat(history.path("items").get(0).path("id").asText()).isEqualTo(group.toString());
    assertThat(history.path("items").get(0).path("runs").get(0).path("id").asText())
        .isEqualTo(run.toString());

    assertPagedStabilityGroup(course, run, group);
    var again = body(confirm(course, key, body).andExpect(status().isCreated()));
    assertThat(again.path("calibration_run_id").asText()).isEqualTo(run.toString());
    assertThat(count("select count(*) from llm.rubric_families where course_id = ?", course)).isEqualTo(1);
    assertThat(count("select count(*) from llm.golden_set_families where course_id = ?", course)).isEqualTo(1);
  }

  private void assertPagedStabilityGroup(UUID course, UUID run, UUID group) throws Exception {
    String path = "/api/llm/courses/" + course + "/calibrations/stability-groups/page";
    var first = body(mvc.perform(asHumanTeacher(get(path).param("size", "1").param("run_id", run.toString()), course))
        .andExpect(status().isOk()));
    assertThat(first.path("total").asLong()).isEqualTo(1);
    assertThat(first.path("items")).hasSize(1);
    assertThat(first.path("items").get(0).path("id").asText()).isEqualTo(group.toString());
    assertThat(first.path("items").get(0).path("runs")).hasSize(3);
    var last = body(mvc.perform(asHumanTeacher(get(path).param("page", "1").param("size", "1"), course))
        .andExpect(status().isOk()));
    assertThat(last.path("items")).isEmpty();
    assertThat(last.path("total").asLong()).isEqualTo(1);
    mvc.perform(asHumanTeacher(get(path).param("size", "101"), course)).andExpect(status().isBadRequest());
  }

  @Test
  void aFailedRunCancelsTheRunsStillQueuedInItsGroup() throws Exception {
    seedCertifiedCalibrationTarget();
    UUID course = UUID.randomUUID();
    var created = body(confirm(course, UUID.randomUUID(), confirmation("EXTERNAL_AI", BundleFixtures.bundle(3)))
        .andExpect(status().isCreated()));
    UUID run = UUID.fromString(created.path("calibration_run_id").asText());
    UUID group = jdbc.queryForObject("select stability_group_id from llm.calibration_runs where id = ?",
        UUID.class, run);

    jdbc.update("update llm.calibration_runs set state = 'FAILED', started_at = now(), finished_at = now()"
        + " where id = ?", run);
    runs.refreshStability(run);

    assertThat(count("select count(*) from llm.calibration_runs where stability_group_id = ?"
        + " and state = 'CANCELLED' and finished_at is not null", group)).isEqualTo(2);
    assertThat(jdbc.queryForObject("select state::text from llm.calibration_stability_groups where id = ?",
        String.class, group)).isEqualTo("FAILED");
    assertThat(jdbc.queryForObject("select finished_at is not null from llm.calibration_stability_groups"
        + " where id = ?", Boolean.class, group)).isTrue();
  }

  @Test
  void twoSimultaneousConfirmationsWithTheSameKeyCreateEverythingOnce() throws Exception {
    seedCertifiedCalibrationTarget();
    UUID course = UUID.randomUUID();
    UUID key = UUID.randomUUID();
    String body = confirmation("EXTERNAL_AI", BundleFixtures.bundle(3));
    var start = new CountDownLatch(1);
    var pool = Executors.newFixedThreadPool(2);
    try {
      List<Future<JsonNode>> answers = new ArrayList<>();
      for (int i = 0; i < 2; i++) {
        answers.add(pool.submit(() -> {
          start.await();
          return body(confirm(course, key, body).andExpect(status().isCreated()));
        }));
      }
      start.countDown();
      String first = answers.get(0).get(1, TimeUnit.MINUTES).path("calibration_run_id").asText();
      String second = answers.get(1).get(1, TimeUnit.MINUTES).path("calibration_run_id").asText();
      assertThat(second).isEqualTo(first);
    } finally {
      pool.shutdownNow();
    }
    assertThat(count("select count(*) from llm.rubric_families where course_id = ?", course)).isEqualTo(1);
    assertThat(count("select count(*) from llm.calibration_stability_groups where course_id = ?", course))
        .isEqualTo(1);
    assertThat(count("select count(*) from llm.calibration_runs where course_id = ?", course)).isEqualTo(3);
  }

  @Test
  void aKeyAlreadyUsedByAnotherCalibrationRunIsAConflict() throws Exception {
    seedCertifiedCalibrationTarget();
    UUID course = UUID.randomUUID();
    UUID key = UUID.randomUUID();
    String body = confirmation("EXTERNAL_AI", BundleFixtures.bundle(3));
    var created = body(confirm(course, key, body).andExpect(status().isCreated()));
    // La corrida pasa a parecer una común del curso: su borrador no viene de una confirmación.
    jdbc.update("update llm.calibration_drafts set baseline = '{}'::jsonb where draft_id = (select"
        + " calibration_draft_id from llm.calibration_runs where id = ?)",
        UUID.fromString(created.path("calibration_run_id").asText()));

    var conflict = body(confirm(course, key, body).andExpect(status().isConflict()));

    assertThat(conflict.path("code").asText()).isEqualTo("LLM_IDEMPOTENCY_KEY_REUSED");
    assertThat(count("select count(*) from llm.rubric_families where course_id = ?", course)).isEqualTo(1);
  }

  @Test
  void whenTheCalibrationCannotStartNothingIsLeftBehind() throws Exception {
    jdbc.update("update llm.model_deployments set calibration_target=false where calibration_target");
    UUID course = UUID.randomUUID();

    confirm(course, UUID.randomUUID(), confirmation("AI_ASSISTED", BundleFixtures.bundle(3)))
        .andExpect(status().isConflict());

    assertThat(count("select count(*) from llm.rubric_families where course_id = ?", course)).isZero();
    assertThat(count("select count(*) from llm.golden_set_families where course_id = ?", course)).isZero();
    assertThat(count("select count(*) from llm.calibration_drafts where course_id = ?", course)).isZero();
  }

  @Test
  void anInvalidBundleOrAMissingKeyIsRejectedBeforeWriting() throws Exception {
    UUID course = UUID.randomUUID();
    var invalid = body(confirm(course, UUID.randomUUID(), confirmation("EXTERNAL_AI", BundleFixtures.bundle(2)))
        .andExpect(status().isUnprocessableEntity()));
    assertThat(invalid.path("code").asText()).isEqualTo("RUBRIC_BUNDLE_INVALID");

    mvc.perform(asHumanTeacher(post(path(course, "confirmations")), course)
        .content(confirmation("EXTERNAL_AI", BundleFixtures.bundle(3)))).andExpect(status().isUnprocessableEntity());
    assertThat(count("select count(*) from llm.rubric_families where course_id = ?", course)).isZero();
  }

  @Test
  void aTeacherOfAnotherCourseIsDenied() throws Exception {
    UUID course = UUID.randomUUID();
    UUID other = UUID.randomUUID();

    mvc.perform(asHumanTeacher(post(path(course, "prompt-previews")), other)
        .content("{\"dimensions\":" + DIMS + "}")).andExpect(status().isForbidden());
  }
}
