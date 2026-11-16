package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseCalibrationPermissionPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.AuthoringJobRunner;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.BundleFixtures;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationPermission;
import ar.edu.utn.frc.tup.piv.llm.provider.fake.FakeProviderAdapter;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.ResultActions;

/** Casos de prueba nuevos para una rúbrica publicada, de punta a punta contra
 * Postgres real: prompt con la rúbrica cargada, IA externa validada, propuesta
 * con la IA de la plataforma y confirmación con cada origen. */
@Import(TestCourseOwnershipConfiguration.class)
class GoldenSetAuthoringIT extends AbstractIntegrationIT {
  private static final String PROMPT = "Quiero casos de prueba para la rúbrica de mi curso de Programación IV, "
      + "con conversaciones breves entre el alumno y el tutor de IA.";

  @Autowired private AuthoringJobRunner runner;
  @MockitoBean CourseCalibrationPermissionPort calibrationPermissions;

  @BeforeEach
  void models() {
    seedFakeFunctionAssignment("generator", FakeProviderAdapter.EVALUATOR_AUTHORING_MODEL_ID);
    lenient().when(calibrationPermissions.permissionOf(any())).thenReturn(CalibrationPermission.ALLOWED);
    var encrypted = crypto.encrypt("{}");
    UUID credentialId = UUID.randomUUID();
    jdbc.update("insert into llm.provider_credentials (organization_id, id, provider_key, display_name, public_configuration,"
            + " encrypted_secrets, secret_nonce, secret_mask, created_by_user_id, state)"
            + " values ('a0000000-0000-4000-8000-000000000001'::uuid, ?, 'fake', ?, '{}'::jsonb, ?, ?, 'fake', ?, 'ACTIVE')",
        credentialId, "golden-authoring-" + credentialId, encrypted.value(), encrypted.nonce(), TEACHER);
    jdbc.update("update llm.model_deployments set calibration_target=false where calibration_target");
    jdbc.update("insert into llm.model_deployments (id, credential_id, provider_key, adapter_version, model_id,"
            + " model_version, capabilities, evaluator_state, calibration_target)"
            + " values (?, ?, 'fake', '1', ?, 'provider-managed', cast(? as jsonb), 'CANDIDATE', true)",
        UUID.randomUUID(), credentialId, FakeProviderAdapter.EVALUATOR_MODEL_ID,
        "{\"kind\":\"chat\",\"context_window_tokens\":131072,\"tokenizer_id\":\"utf8-codepoint/4\","
            + "\"snapshot_version\":\"deployment-capabilities/1\",\"signature\":\"sha256:" + "0".repeat(64)
            + "\",\"observed_at\":\"2026-10-22T05:30:00Z\"}");
  }

  @AfterEach
  void noCalibrationTarget() {
    jdbc.update("update llm.model_deployments set calibration_target=false where calibration_target");
  }

  private ResultActions send(UUID course, String path, String content) throws Exception {
    return mvc.perform(asHumanTeacher(post("/api/llm/courses/" + course + path), course)
        .header("Idempotency-Key", UUID.randomUUID().toString()).content(content));
  }

  private UUID publishedRubric(UUID course) throws Exception {
    return publishedRubric(course, "Rúbrica " + course, BundleFixtures.bundle(3));
  }

  private UUID publishedRubric(UUID course, String name, ObjectNode bundle) throws Exception {
    ObjectNode body = BundleFixtures.MAPPER.createObjectNode().put("origin", "MANUAL").put("rubric_name", name);
    body.set("bundle", bundle);
    var created = body(send(course, "/rubric-authoring/confirmations", body.toString()).andExpect(status().isCreated()));
    return UUID.fromString(created.path("rubric_version_id").asText());
  }

  private ResultActions confirm(UUID course, UUID pack, String origin, String name, JsonNode cases) throws Exception {
    ObjectNode body = BundleFixtures.MAPPER.createObjectNode().put("origin", origin).put("name", name);
    body.set("golden_cases", cases);
    return send(course, "/rubric-packs/" + pack + "/golden-set-confirmations", body.toString());
  }

  private int originCount(UUID goldenSet, String origin) {
    Integer total = jdbc.queryForObject("select count(*) from llm.golden_set_cases where golden_set_version_id = ?"
        + " and safe_metadata ->> 'origin' = ?", Integer.class, goldenSet, origin);
    return total == null ? 0 : total;
  }

  @Test
  void theExternalAiFlowLoadsTheRubricValidatesThePasteAndConfirmsWithItsOrigin() throws Exception {
    UUID course = UUID.randomUUID();
    UUID pack = publishedRubric(course);
    String base = "/rubric-packs/" + pack + "/golden-set-authoring";

    var preview = body(send(course, base + "/prompt-previews", "{}").andExpect(status().isOk()));
    assertThat(preview.path("user_prompt").asText()).contains("Autonomía (clave autonomia, peso 60 %)")
        .contains("Bajo (20)");
    var template = body(send(course, base + "/external-templates",
        "{\"user_prompt\":" + BundleFixtures.MAPPER.writeValueAsString(preview.path("user_prompt").asText()) + "}")
        .andExpect(status().isOk()));
    assertThat(template.path("json_template").has("dimensions")).isFalse();
    assertThat(template.path("json_template").path("golden_cases")).hasSize(3);

    ObjectNode pasted = BundleFixtures.bundle(3);
    pasted.remove("dimensions");
    var valid = body(send(course, base + "/external-validations",
        "{\"pasted_text\":" + BundleFixtures.MAPPER.writeValueAsString("```json\n" + pasted + "\n```") + "}")
        .andExpect(status().isOk()));
    assertThat(valid.path("valid").asBoolean()).isTrue();
    var wrong = body(send(course, base + "/external-validations",
        "{\"pasted_text\":" + BundleFixtures.MAPPER.writeValueAsString(BundleFixtures.bundle(3).toString()) + "}")
        .andExpect(status().isOk()));
    assertThat(wrong.path("valid").asBoolean()).isFalse();
    assertThat(wrong.path("errors").get(0).path("path").asText()).isEqualTo("$.dimensions");

    var created = body(confirm(course, pack, "EXTERNAL_AI", "Casos externos", valid.path("bundle").path("golden_cases"))
        .andExpect(status().isCreated()));
    UUID golden = UUID.fromString(created.path("golden_set_version_id").asText());
    assertThat(originCount(golden, "EXTERNAL_AI")).isEqualTo(3);
    assertThat(jdbc.queryForObject("select golden_set_version_id from llm.calibration_runs where id = ?",
        UUID.class, UUID.fromString(created.path("calibration_run_id").asText()))).isEqualTo(golden);
  }

  @Test
  void aRubricOfAnotherCourseOrAnUnknownOneIsNotFound() throws Exception {
    UUID course = UUID.randomUUID();
    UUID pack = publishedRubric(course);

    send(UUID.randomUUID(), "/rubric-packs/" + pack + "/golden-set-authoring/prompt-previews", "{}")
        .andExpect(status().isNotFound());
    send(course, "/rubric-packs/" + UUID.randomUUID() + "/golden-set-authoring/external-validations",
        "{\"pasted_text\":\"{}\"}").andExpect(status().isNotFound());
    confirm(course, pack, "OTHER", "Casos", BundleFixtures.bundle(3).get("golden_cases"))
        .andExpect(status().isUnprocessableEntity());
  }

  @Test
  void thePlatformAiProposesCasesForTheRubricAndTheyAreConfirmedWithTheirOrigin() throws Exception {
    UUID course = UUID.randomUUID();
    UUID pack = publishedRubric(course);
    String base = "/rubric-packs/" + pack + "/golden-set-authoring/proposals";
    int logged = loggedCalls(course);

    var accepted = body(send(course, base, "{\"user_prompt\":\"" + PROMPT + "\"}").andExpect(status().isAccepted()));
    assertThat(accepted.path("status").asText()).isEqualTo("QUEUED");
    send(course, base, "{\"user_prompt\":\"" + PROMPT + "\"}").andExpect(status().is4xxClientError());

    while (runner.runNext()) {
      // Corre lo encolado por este y otros tests del mismo contexto.
    }

    var proposal = body(mvc.perform(asHumanTeacher(get("/api/llm/courses/" + course + base + "/"
        + accepted.path("id").asText()), course)).andExpect(status().isOk()));
    assertThat(proposal.path("status").asText()).isEqualTo("COMPLETED");
    var cases = proposal.path("result").path("golden_cases");
    assertThat(cases).hasSize(3);
    assertThat(proposal.path("result").has("dimensions")).isFalse();
    assertThat(proposal.path("result").path("provenance").path("origin").asText()).isEqualTo("AI_ASSISTED");
    assertThat(cases.get(0).path("reference_scores").path("autonomia").asInt()).isBetween(15, 95);
    // El ensayo del evaluador va aparte de la referencia y no la reemplaza.
    assertThat(cases.get(0).path("rehearsal_scores").path("autonomia").asInt()).isBetween(0, 100);
    assertThat(proposal.path("result").path("provenance").path("generator_version").asText())
        .isEqualTo("golden-case-v4");
    // La propuesta pasa por el AI Gateway: queda registrada en el consumo del curso.
    assertThat(loggedCalls(course)).isGreaterThan(logged);

    var created = body(confirm(course, pack, "AI_ASSISTED", "Casos de la IA", cases).andExpect(status().isCreated()));
    UUID confirmed = UUID.fromString(created.path("golden_set_version_id").asText());
    assertThat(originCount(confirmed, "AI_ASSISTED")).isEqualTo(3);
    assertRehearsalKeptWithEachCase(course, confirmed, cases);

    // La propuesta es de esta rúbrica: bajo otra rúbrica publicada del curso no existe.
    ObjectNode variant = BundleFixtures.bundle(3);
    var first = (ObjectNode) variant.path("dimensions").get(0);
    first.put("description", "Otro criterio");
    first.path("levels").fields().forEachRemaining(level -> ((ObjectNode) level.getValue()).put("behavior", "Otro"));
    UUID other = publishedRubric(course, "Otra rúbrica " + course, variant);
    mvc.perform(asHumanTeacher(get("/api/llm/courses/" + course + "/rubric-packs/" + other
        + "/golden-set-authoring/proposals/" + accepted.path("id").asText()), course))
        .andExpect(status().isNotFound());
  }

  // El ensayo de la propuesta queda en cada caso, lo devuelve el detalle y lo conserva la versión clonada.
  private void assertRehearsalKeptWithEachCase(UUID course, UUID goldenSet, JsonNode proposed) throws Exception {
    var detail = body(mvc.perform(asHumanTeacher(get("/api/llm/courses/" + course + "/golden-sets/" + goldenSet), course))
        .andExpect(status().isOk()));
    assertThat(detail.path("cases")).hasSize(3);
    for (int i = 0; i < 3; i++) {
      JsonNode saved = detail.path("cases").get(i).path("rehearsal_scores");
      assertThat(saved.isObject()).as("caso " + i).isTrue();
      assertThat(saved).as("caso " + i).isEqualTo(proposed.get(i).path("rehearsal_scores"));
      assertThat(detail.path("cases").get(i).path("reference_scores")).as("la referencia no es el ensayo")
          .isEqualTo(proposed.get(i).path("reference_scores"));
    }
    var next = body(mvc.perform(asHumanTeacher(post("/api/llm/courses/" + course + "/golden-sets/" + goldenSet
        + "/next-version"), course)).andExpect(status().isCreated()));
    var cloned = body(mvc.perform(asHumanTeacher(get("/api/llm/courses/" + course + "/golden-sets/"
        + next.path("id").asText()), course)).andExpect(status().isOk()));
    assertThat(cloned.path("cases")).hasSize(3);
    for (int i = 0; i < 3; i++) {
      assertThat(cloned.path("cases").get(i).path("rehearsal_scores")).as("clon, caso " + i)
          .isEqualTo(detail.path("cases").get(i).path("rehearsal_scores"));
    }
  }

  @Test
  void aTeacherBundleCaseHasNoRehearsalAndTheDetailOmitsIt() throws Exception {
    UUID course = UUID.randomUUID();
    UUID pack = publishedRubric(course);
    var created = body(confirm(course, pack, "MANUAL", "Casos del docente", BundleFixtures.bundle(3).get("golden_cases"))
        .andExpect(status().isCreated()));
    UUID golden = UUID.fromString(created.path("golden_set_version_id").asText());

    assertThat(jdbc.queryForObject("select count(*) from llm.golden_set_cases where golden_set_version_id = ?"
        + " and rehearsal_scores is null", Integer.class, golden)).isEqualTo(3);
    var detail = body(mvc.perform(asHumanTeacher(get("/api/llm/courses/" + course + "/golden-sets/" + golden), course))
        .andExpect(status().isOk()));
    assertThat(detail.path("cases")).hasSize(3);
    detail.path("cases").forEach(item -> assertThat(item.has("rehearsal_scores")).isFalse());
  }

  @Test
  void aMalformedRehearsalRejectsTheConfirmation() throws Exception {
    UUID course = UUID.randomUUID();
    UUID pack = publishedRubric(course);
    var cases = BundleFixtures.bundle(3).get("golden_cases").deepCopy();
    ((ObjectNode) cases.get(0)).putObject("rehearsal_scores").put("autonomia", 500);
    confirm(course, pack, "AI_ASSISTED", "Ensayo roto", cases).andExpect(status().is4xxClientError());
  }

  private int loggedCalls(UUID course) {
    Integer total = jdbc.queryForObject("select count(*) from llm.ai_call_log where course_cohort_id = ?",
        Integer.class, course);
    return total == null ? 0 : total;
  }
}
