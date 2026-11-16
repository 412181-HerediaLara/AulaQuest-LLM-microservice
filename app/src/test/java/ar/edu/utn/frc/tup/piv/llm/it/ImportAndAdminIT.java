package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseCalibrationPermissionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationPermission;
import ar.edu.utn.frc.tup.piv.llm.provider.fake.FakeProviderAdapter;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@Import(TestCourseOwnershipConfiguration.class)
class ImportAndAdminIT extends AbstractIntegrationIT {
  private static final String ROW = GoldenSetFlowIT.CASE.replaceAll("\\s+", " ");
  /** Desde C3 la propuesta asistida exige las dimensiones de la rúbrica (sin ellas, 400). */
  private static final String PROPOSAL_BODY = "{\"count\":2,\"challenge_context\":{\"external_challenge_id\":\"ch-suma\",\"statement\":\"Sumá una lista\"},\"dimensions\":[{\"key\":\"autonomia\","
      + "\"name\":\"Autonomía\",\"weight\":100,\"description\":\"Intenta antes\",\"anchors\":"
      + "{\"low\":{\"behavior\":\"bajo\",\"reference_score\":20},"
      + "\"medium\":{\"behavior\":\"medio\",\"reference_score\":55},"
      + "\"high\":{\"behavior\":\"alto\",\"reference_score\":90}}}]}";

  private String draft(UUID c) throws Exception {
    return body(mvc.perform(
                asHumanTeacher(post("/api/llm/courses/" + c + "/golden-sets"), c)
                    .content("{\"name\":\"Import\"}"))
            .andExpect(status().isCreated()))
        .path("id")
        .asText();
  }

  private String batch(UUID c, String goldenSetId, String rows) throws Exception {
    String req =
        "{\"golden_set_version_id\":\""
            + goldenSetId
            + "\",\"format\":\"JSON\",\"rows\":["
            + rows
            + "]}";
    return body(mvc.perform(
                asHumanTeacher(post("/api/llm/courses/" + c + "/golden-set-imports"), c)
                    .header("Idempotency-Key", UUID.randomUUID().toString())
                    .content(req))
            .andExpect(status().isCreated()))
        .path("id")
        .asText();
  }

  @Test
  void validBatchIsValidatedAndCommittedIntoTheDraft() throws Exception {
    UUID c = UUID.randomUUID();
    String gid = draft(c);
    String bid = batch(c, gid, ROW + "," + ROW);
    String base = "/api/llm/courses/" + c + "/golden-set-imports/" + bid;

    var validated =
        body(mvc.perform(asHumanTeacher(post(base + "/validate"), c)).andExpect(status().isOk()));
    assertThat(validated.path("state").asText()).isEqualTo("READY");
    mvc.perform(asHumanTeacher(post(base + "/commit"), c)).andExpect(status().isCreated());

    var detail =
        body(
            mvc.perform(asHumanTeacher(get("/api/llm/courses/" + c + "/golden-sets/" + gid), c))
                .andExpect(status().isOk()));
    assertThat(detail.path("cases")).hasSize(2);
    // Un lote ya confirmado no se puede volver a confirmar.
    mvc.perform(asHumanTeacher(post(base + "/commit"), c)).andExpect(status().isConflict());
  }

  @Test
  void invalidRowsBlockTheCommit() throws Exception {
    UUID c = UUID.randomUUID();
    String bid = batch(c, draft(c), "{\"author\":\"sin puntajes\"}");
    String base = "/api/llm/courses/" + c + "/golden-set-imports/" + bid;
    assertThat(
            body(mvc.perform(asHumanTeacher(post(base + "/validate"), c)).andExpect(status().isOk()))
                .path("state")
                .asText())
        .isEqualTo("FAILED");
    mvc.perform(asHumanTeacher(post(base + "/commit"), c)).andExpect(status().isConflict());
  }

  @Test
  void unsupportedFormatIsRejected() throws Exception {
    UUID c = UUID.randomUUID();
    mvc.perform(
            asHumanTeacher(post("/api/llm/courses/" + c + "/golden-set-imports"), c)
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .content(
                    "{\"golden_set_version_id\":\"" + draft(c) + "\",\"format\":\"XML\",\"rows\":[]}"))
        .andExpect(status().isUnprocessableEntity());
  }

  @Test
  void modelAssignmentsAreReadAndReplaced() throws Exception {
    // La V26 guarda la asignación como despliegue real: el @BeforeEach de la base siembra
    // tutor/evaluator/embedding.
    var current =
        body(
            mvc.perform(asAdmin(get("/api/llm/model-assignments/TUTOR")))
                .andExpect(status().isOk()));
    assertThat(current.path("model_deployment_id").asText()).isNotBlank();

    String target = fakeDeployment("evaluator").toString();
    mvc.perform(
            asAdmin(put("/api/llm/model-assignments/TUTOR"))
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .content("{\"model_deployment_id\":\"" + target + "\"}"))
        .andExpect(status().isOk());
    assertThat(
            body(mvc.perform(asAdmin(get("/api/llm/model-assignments/tutor")))
                    .andExpect(status().isOk()))
                .path("model_deployment_id")
                .asText())
        .isEqualTo(target);
    mvc.perform(asAdmin(get("/api/llm/model-assignments/NOPE")))
        .andExpect(status().isUnprocessableEntity());
    mvc.perform(
            asAdmin(put("/api/llm/model-assignments/TUTOR"))
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .content("{}"))
        .andExpect(status().isUnprocessableEntity());
  }

  @Test
  void tutorCandidatesRejectRepeatedProvidersAndIneligibleDeployments() throws Exception {
    String tutor = fakeDeployment("tutor").toString();
    String evaluator = fakeDeployment("evaluator").toString();
    String candidates = "/api/llm/model-assignments/TUTOR/candidates";

    mvc.perform(
            asAdmin(put(candidates))
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .content("{\"principal_model_deployment_id\":\"" + tutor + "\",\"backups\":[{\"model_deployment_id\":\""
                    + evaluator + "\",\"priority\":1}]}"))
        .andExpect(status().isUnprocessableEntity());

    jdbc.update("update llm.model_deployments set state='DISABLED' where id=?", fakeDeployment("tutor"));
    try {
      mvc.perform(
              asAdmin(put(candidates))
                  .header("Idempotency-Key", UUID.randomUUID().toString())
                  .content("{\"principal_model_deployment_id\":\"" + tutor + "\",\"backups\":[]}"))
          .andExpect(status().isUnprocessableEntity());
    } finally {
      jdbc.update("update llm.model_deployments set state='ENABLED' where id=?", fakeDeployment("tutor"));
    }
  }

  @Test
  void institutionalCalibrationRequiresProfileAndTarget() throws Exception {
    UUID c = UUID.randomUUID();
    // El perfil institucional es global; se parte de un estado conocido para que el caso sea
    // determinista.
    jdbc.update("delete from llm.institutional_calibration_profiles");
    // Las rutas institucionales exigen rol ADMIN + scope llm.institutional-calibration.manage:
    // la identidad correcta es asAdmin (con asTeacher nunca se llega a la regla de negocio).
    mvc.perform(asHumanAdmin(get("/api/llm/admin/institutional-calibration/profile")))
        .andExpect(status().isConflict());
    mvc.perform(
            asHumanAdmin(post("/api/llm/admin/institutional-calibration/profile"))
                .content(
                    "{\"golden_set_version_id\":\""
                        + draft(c)
                        + "\",\"rubric_version_id\":\"10000000-0000-0000-0000-000000000002\"}"))
        .andExpect(status().isConflict());
    mvc.perform(asHumanAdmin(get("/api/llm/admin/institutional-calibration/runs")))
        .andExpect(status().isOk());
    mvc.perform(
            asHumanAdmin(post("/api/llm/admin/institutional-calibration/runs"))
                .header("Idempotency-Key", UUID.randomUUID().toString()))
        .andExpect(status().isConflict());
  }

  @MockitoBean CourseCalibrationPermissionPort calibrationPermissions;

  @BeforeEach
  void teacherMayPropose() {
    seedFakeFunctionAssignment("generator", FakeProviderAdapter.EVALUATOR_AUTHORING_MODEL_ID);
    lenient().when(calibrationPermissions.permissionOf(any())).thenReturn(CalibrationPermission.ALLOWED);
  }

  @Test
  void syntheticProposalsAndAnonymizedPreviews() throws Exception {
    UUID c = UUID.randomUUID();
    String base = "/api/llm/courses/" + c + "/synthetic-golden-set-cases";
    var accepted =
        body(
            mvc.perform(asHumanTeacher(post(base), c).content(PROPOSAL_BODY))
                .andExpect(status().isAccepted()));
    assertThat(accepted.path("state").asText()).isEqualTo("QUEUED");
    // La propuesta se arma en un job asíncrono: el contrato solo promete el encolado y la
    // consulta por id (el procesamiento lo cubre GoldenSetAssistedIT).
    var proposal =
        body(
            mvc.perform(asHumanTeacher(get(base + "/" + accepted.path("id").asText()), c))
                .andExpect(status().isOk()));
    assertThat(proposal.path("id").asText()).isEqualTo(accepted.path("id").asText());
    mvc.perform(asHumanTeacher(post(base), c).content(PROPOSAL_BODY))
        .andExpect(status().isAccepted());
    // Sin dimensions la propuesta se rechaza.
    mvc.perform(asHumanTeacher(post(base), c).content("{\"count\":2}"))
        .andExpect(status().isBadRequest());
    mvc.perform(asHumanTeacher(post(base), c)).andExpect(status().isBadRequest());

    mvc.perform(asTeacher(get("/api/llm/courses/" + c + "/eligible-interactions"), c))
        .andExpect(status().isOk());
    mvc.perform(
                asTeacher(
                    post(
                        "/api/llm/courses/"
                            + c
                            + "/eligible-interactions/e1111111-1111-1111-1111-111111111111/anonymize-preview"),
                    c))
            .andExpect(status().isNotFound());
    mvc.perform(
            asTeacher(
                post(
                    "/api/llm/courses/"
                        + c
                        + "/eligible-interactions/"
                        + UUID.randomUUID()
                        + "/anonymize-preview"),
                c))
        .andExpect(status().isNotFound());
    mvc.perform(asHumanTeacher(get("/api/llm/courses/" + c + "/golden-set-update-proposals"), c))
        .andExpect(status().isOk());
  }
}
