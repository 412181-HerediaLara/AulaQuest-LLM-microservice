package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.authoring.RubricDimensionRequest;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseCalibrationPermissionPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.AuthoringJobRunner;
import ar.edu.utn.frc.tup.piv.llm.application.service.authoring.EvaluatorAuthoringService;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobKind;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringJobStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.GoldenSetProposalInput;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.GoldenSetProposalResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationPermission;
import ar.edu.utn.frc.tup.piv.llm.provider.fake.FakeProviderAdapter;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** Generador de casos del golden set asistido: la IA propone casos con notas objetivo. Sin ruta HTTP
 * (decisión 19): se prueba el caso de uso, que sigue vivo en la cola de autoría. */
@Import(TestCourseOwnershipConfiguration.class)
class GoldenSetAssistedIT extends AbstractIntegrationIT {
  private static final String ANCHORS = "\"anchors\":{\"low\":{\"behavior\":\"bajo\",\"reference_score\":20},"
      + "\"medium\":{\"behavior\":\"medio\",\"reference_score\":55},\"high\":{\"behavior\":\"alto\",\"reference_score\":90}}";
  private static final String BODY = "{\"count\":3,\"teacher_prompt\":\"Mirá la autonomía\","
      + "\"challenge_context\":{\"external_challenge_id\":\"ch-suma\",\"statement\":\"Sumá los elementos de una lista\"},"
      + "\"dimensions\":[{\"key\":\"autonomia\",\"name\":\"Autonomía\",\"weight\":60,\"description\":\"Intenta antes\","
      + ANCHORS + "},{\"key\":\"claridad\",\"name\":\"Claridad\",\"weight\":40,\"description\":\"Explica\"," + ANCHORS + "}]}";

  @Autowired private AuthoringJobRunner runner;
  @Autowired private EvaluatorAuthoringService authoring;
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
  void theGeneratorProposesCasesWithTheTargetAsReference() throws Exception {
    UUID course = UUID.randomUUID();
    var input = json.readValue(BODY, ProposeInput.class).toDomain();
    var actor = new CallerIdentity("test", TEACHER, "assisted-" + UUID.randomUUID(), null);
    var queued = authoring.submit(
        new EvaluatorAuthoringService.Submission(course, AuthoringJobKind.GOLDEN_SET_PROPOSAL, input, null), actor);
    assertThat(queued.status()).isEqualTo(AuthoringJobStatus.QUEUED);

    while (runner.runNext()) {
      // Corre lo encolado por este y otros tests del mismo contexto.
    }

    var job = authoring.find(course, AuthoringJobKind.GOLDEN_SET_PROPOSAL, queued.id()).orElseThrow();
    assertThat(job.status()).isEqualTo(AuthoringJobStatus.COMPLETED);
    var result = json.readValue(job.payload().result(), GoldenSetProposalResult.class);
    assertThat(result.cases()).hasSize(3);
    var high = result.cases().get(2);
    assertThat(high.targetLevel()).isIn("LOW", "MEDIUM", "HIGH");
    // La referencia es el vector objetivo del caso (bandas 15..35, 45..65, 75..95), no la nota del evaluador.
    assertThat(high.referenceScores().get("autonomia")).isBetween(15, 95);
    assertThat(high.referenceScores().get("claridad")).isBetween(15, 95);
    assertThat(result.provenance().generatorVersion()).isEqualTo("golden-case-v6"); // v6: target-mode=LEVELS por defecto
  }

  /** Pedido tal como lo armaba el front; el contrato HTTP se retiró, el caso de uso sigue. */
  private record ProposeInput(Integer count, @JsonProperty("teacher_prompt") String teacherPrompt,
      @JsonProperty("challenge_context") Context challengeContext, List<RubricDimensionRequest> dimensions) {
    GoldenSetProposalInput toDomain() {
      return new GoldenSetProposalInput(teacherPrompt, challengeContext.statement(),
          challengeContext.externalChallengeId(), dimensions.stream().map(RubricDimensionRequest::toDomain).toList(),
          count);
    }
  }

  private record Context(@JsonProperty("external_challenge_id") String externalChallengeId, String statement) { }
}
