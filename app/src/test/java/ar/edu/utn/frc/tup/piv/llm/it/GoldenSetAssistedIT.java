package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseCalibrationPermissionPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.AuthoringJobRunner;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationPermission;
import ar.edu.utn.frc.tup.piv.llm.provider.fake.FakeProviderAdapter;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** Golden set asistido de punta a punta: la IA propone casos con notas
 * sugeridas y el docente carga uno con el flujo de siempre (DRAFT). */
@TestPropertySource(properties = {
    "llm.evaluation.detailed-prompt.enabled=true",
    "llm.evaluation.detailed-prompt.poll-delay-ms=3600000"})
@Import(TestCourseOwnershipConfiguration.class)
class GoldenSetAssistedIT extends AbstractIntegrationIT {
  private static final String ANCHORS = "\"anchors\":{\"low\":{\"behavior\":\"bajo\",\"reference_score\":20},"
      + "\"medium\":{\"behavior\":\"medio\",\"reference_score\":55},\"high\":{\"behavior\":\"alto\",\"reference_score\":90}}";
  private static final String BODY = "{\"count\":3,\"teacher_prompt\":\"Mirá la autonomía\","
      + "\"challenge_context\":{\"external_challenge_id\":\"ch-suma\",\"statement\":\"Sumá los elementos de una lista\"},"
      + "\"dimensions\":[{\"key\":\"autonomia\",\"name\":\"Autonomía\",\"weight\":60,\"description\":\"Intenta antes\","
      + ANCHORS + "},{\"key\":\"claridad\",\"name\":\"Claridad\",\"weight\":40,\"description\":\"Explica\"," + ANCHORS + "}]}";

  @Autowired private AuthoringJobRunner runner;
  @MockitoBean CourseCalibrationPermissionPort calibrationPermissions;

  @BeforeEach
  void authoringModel() {
    seedFakeFunctionAssignment("generator", FakeProviderAdapter.EVALUATOR_AUTHORING_MODEL_ID);
    lenient().when(calibrationPermissions.permissionOf(any())).thenReturn(CalibrationPermission.ALLOWED);
    // Las notas las pone el modelo con el que el curso calibra: el evaluador fake.
    var encrypted = crypto.encrypt("{}");
    UUID credentialId = UUID.randomUUID();
    jdbc.update("insert into llm.provider_credentials (organization_id, id, provider_key, display_name, public_configuration,"
            + " encrypted_secrets, secret_nonce, secret_mask, created_by_user_id, state)"
            + " values ('a0000000-0000-4000-8000-000000000001'::uuid, ?, 'fake', ?, '{}'::jsonb, ?, ?, 'fake', ?, 'ACTIVE')",
        credentialId, "assisted-" + credentialId, encrypted.value(), encrypted.nonce(), TEACHER);
    jdbc.update("update llm.model_deployments set calibration_target=false where calibration_target");
    jdbc.update("insert into llm.model_deployments (id, credential_id, provider_key, adapter_version, model_id,"
            + " model_version, capabilities, evaluator_state, calibration_target)"
            + " values (?, ?, 'fake', '1', ?, 'provider-managed', '{}'::jsonb, 'CANDIDATE', true)",
        UUID.randomUUID(), credentialId, FakeProviderAdapter.EVALUATOR_MODEL_ID);
  }

  @AfterEach
  void noCalibrationTarget() {
    jdbc.update("update llm.model_deployments set calibration_target=false where calibration_target");
  }

  @Test
  void theTeacherLoadsAnAssistedCaseWithTheSuggestedScores() throws Exception {
    UUID course = UUID.randomUUID();
    String base = "/api/llm/courses/" + course + "/synthetic-golden-set-cases";
    var accepted = body(mvc.perform(asHumanTeacher(post(base), course).content(BODY)).andExpect(status().isAccepted()));
    assertThat(accepted.path("state").asText()).isEqualTo("QUEUED");

    while (runner.runNext()) {
      // Corre lo encolado por este y otros tests del mismo contexto.
    }

    var proposal = body(mvc.perform(asHumanTeacher(get(base + "/" + accepted.path("id").asText()), course))
        .andExpect(status().isOk()));
    assertThat(proposal.path("state").asText()).isEqualTo("COMPLETED");
    assertThat(proposal.path("items")).hasSize(3);
    JsonNode high = proposal.path("items").get(2);
    assertThat(high.path("review_state").asText()).isEqualTo("DRAFT");
    assertThat(high.path("suggestion").path("target_level").asText()).isEqualTo("HIGH");
    // La nota la pone el evaluador del curso (el fake puntúa entre 55 y 95), no el generador (HIGH = 90).
    var scores = high.path("suggestion").path("reference_scores");
    assertThat(scores.path("autonomia").asInt()).isBetween(55, 95);
    assertThat(scores.path("claridad").asInt()).isBetween(55, 95);

    String goldenSets = "/api/llm/courses/" + course + "/golden-sets";
    String version = body(mvc.perform(asHumanTeacher(post(goldenSets), course).content("{\"name\":\"Asistido\"}"))
        .andExpect(status().isCreated())).path("id").asText();
    var caseBody = json.createObjectNode();
    caseBody.set("transcript", high.path("transcript"));
    caseBody.set("challengeContext", high.path("challengeContext"));
    caseBody.set("reference_scores", high.path("suggestion").path("reference_scores"));
    caseBody.set("score_justifications", high.path("suggestion").path("score_justifications"));
    mvc.perform(asHumanTeacher(post(goldenSets + "/" + version + "/cases"), course).content(caseBody.toString()))
        .andExpect(status().isCreated());
  }

  @Test
  void withoutARubricTheSameRouteKeepsTheTemplates() throws Exception {
    UUID course = UUID.randomUUID();
    var templates = body(mvc.perform(asHumanTeacher(post("/api/llm/courses/" + course + "/synthetic-golden-set-cases"),
        course).content("{\"count\":2}")).andExpect(status().isAccepted()));

    assertThat(templates.path("items")).hasSize(2);
    assertThat(templates.path("items").get(0).has("suggestion")).isFalse();
  }
}
