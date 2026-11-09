package ar.edu.utn.frc.tup.piv.llm.api;

import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.InstitutionalCalibrationController;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.calibration.CalibrationRunResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationRunRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationAuditPort;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Dimension;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;

class InstitutionalCalibrationControllerTest {
  private final CalibrationRunRepository runs = mock(CalibrationRunRepository.class);
  private final ProviderCredentialRepository deployments = mock(ProviderCredentialRepository.class);
  private final GoldenSetAuthorization auth = mock(GoldenSetAuthorization.class);
  private final InstitutionalCalibrationController controller =
      new InstitutionalCalibrationController(runs, deployments, auth, mock(CalibrationAuditPort.class), TestOrganization.scope());
  private final HttpHeaders headers = new HttpHeaders();
  private final UUID actor = UUID.randomUUID();

  InstitutionalCalibrationControllerTest() {
    when(auth.requirePermittedUserOrInstitutionalManager())
        .thenReturn(new CallerIdentity("svc", actor, "req", null));
    when(auth.requireInstitutionalReader())
        .thenReturn(new CallerIdentity("svc", actor, "req", null));
  }

  private static String codeAndStatus(CodedException exception) {
    return exception.code() + ":" + LlmErrorCode.statusOf(exception).value();
  }

  @Test
  void profileReturnsConfiguredProfile() {
    var p =
        new CalibrationRunRepository.Profile(UUID.randomUUID(), UUID.randomUUID(), Instant.now());
    when(runs.profile(TestOrganization.ID)).thenReturn(Optional.of(p));
    assertThat(controller.profile().goldenSetVersionId()).isEqualTo(p.goldenSetVersionId());
    assertThat(controller.profile().rubricVersionId()).isEqualTo(p.rubricVersionId());
  }

  @Test
  void profileFailsWhenNotConfigured() {
    when(runs.profile(TestOrganization.ID)).thenReturn(Optional.empty());
    assertThatThrownBy(() -> controller.profile())
        .isInstanceOfSatisfying(CodedException.class, e -> assertThat(codeAndStatus(e))
            .isEqualTo("LLM_INSTITUTIONAL_PROFILE_NOT_CONFIGURED:409"))
        .hasMessageContaining("perfil institucional");
  }

  @Test
  void readsUseTheReaderGuardAndWritesKeepTheAdminGuard() {
    when(runs.profile(TestOrganization.ID)).thenReturn(Optional.empty());
    when(runs.listPlatform(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID)).thenReturn(List.of());
    when(runs.byId(any())).thenReturn(Optional.empty());

    assertThatThrownBy(() -> controller.profile()).isInstanceOf(CodedException.class);
    controller.list(null, null);
    assertThatThrownBy(() -> controller.get(UUID.randomUUID()))
        .isInstanceOf(RuntimeException.class);
    controller.configure(
        new InstitutionalCalibrationController.ProfileRequest(UUID.randomUUID(), UUID.randomUUID()));

    verify(auth, times(3)).requireInstitutionalReader();
    verify(auth, times(1)).requirePermittedUserOrInstitutionalManager();
  }

  @Test
  void configureSavesProfile() {
    var req =
        new InstitutionalCalibrationController.ProfileRequest(UUID.randomUUID(), UUID.randomUUID());
    controller.configure(req);
    verify(runs).profile(TestOrganization.ID, req.goldenSetVersionId(), req.rubricVersionId(), actor);
  }

  @Test
  void listReturnsPlatformRuns() {
    var run = new CalibrationRunRepository.Run(UUID.randomUUID(), "PASSED", 0);
    when(runs.listPlatform(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID)).thenReturn(List.of(run));
    when(runs.countPlatform(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID)).thenReturn(1L);
    var page = controller.list(null, null);
    assertThat(page.items()).extracting("id").containsExactly(run.id());
    assertThat(page.total()).isEqualTo(1L);
    assertThat(page.limit()).isNull();
    assertThat(page.offset()).isNull();
  }

  @Test
  void listPagesWithLimitAndOffset() {
    var run = new CalibrationRunRepository.Run(UUID.randomUUID(), "PASSED", 0);
    when(runs.listPlatform(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID, 5, 10L)).thenReturn(List.of(run));
    when(runs.countPlatform(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID)).thenReturn(42L);
    var page = controller.list(5, 10L);
    assertThat(page.items()).hasSize(1);
    assertThat(page.total()).isEqualTo(42L);
    assertThat(page.limit()).isEqualTo(5);
    assertThat(page.offset()).isEqualTo(10L);
  }

  @Test
  void listWithOnlyOffsetReadsToTheEnd() {
    when(runs.listPlatform(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID, Integer.MAX_VALUE, 3L)).thenReturn(List.of());
    assertThat(controller.list(null, 3L).items()).isEmpty();
  }

  @Test
  void listWithOnlyLimitStartsAtZero() {
    when(runs.listPlatform(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID, 20, 0L)).thenReturn(List.of());
    assertThat(controller.list(20, null).items()).isEmpty();
  }

  @Test
  void listRejectsOutOfRangePaging() {
    assertThatThrownBy(() -> controller.list(0, null)).isInstanceOf(CodedException.class);
    assertThatThrownBy(() -> controller.list(101, null)).isInstanceOf(CodedException.class);
    assertThatThrownBy(() -> controller.list(null, -1L)).isInstanceOf(CodedException.class);
    assertThatThrownBy(() -> controller.list(0, -1L)).isInstanceOf(CodedException.class);
  }

  @Test
  void createSavesPlatformRun() {
    var p =
        new CalibrationRunRepository.Profile(UUID.randomUUID(), UUID.randomUUID(), Instant.now());
    when(runs.profile(TestOrganization.ID)).thenReturn(Optional.of(p));
    var d =
        new ProviderCredentialRepository.Deployment(
        new ProviderCredentialRepository.DeploymentIdentity(UUID.randomUUID(), UUID.randomUUID(), "openai", "gpt", "gpt-4"),
        new ProviderCredentialRepository.DeploymentStatus("ACTIVE", Instant.now(), 1, Instant.now(), java.util.Map.of()));
    when(deployments.calibrationTarget()).thenReturn(Optional.of(d));
    var run = new CalibrationRunRepository.Run(UUID.randomUUID(), "QUEUED", 0);
    UUID key = UUID.randomUUID();
    when(runs.createPlatform(
            new CalibrationRunRepository.CalibrationTarget(p.rubricVersionId(), p.goldenSetVersionId(), d.id()),
            key,
            actor))
        .thenReturn(run);

    var res = controller.create(key, null);
    assertThat(res.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
    assertThat(res.getBody().id()).isEqualTo(run.id());
  }

  @Test
  void createUsesTheChosenCandidateWithoutTouchingTheGlobalTarget() {
    var p =
        new CalibrationRunRepository.Profile(UUID.randomUUID(), UUID.randomUUID(), Instant.now());
    when(runs.profile(TestOrganization.ID)).thenReturn(Optional.of(p));
    var chosen =
        new ProviderCredentialRepository.Deployment(
        new ProviderCredentialRepository.DeploymentIdentity(UUID.randomUUID(), UUID.randomUUID(), "openai", "gpt", "gpt-5"),
        new ProviderCredentialRepository.DeploymentStatus("ACTIVE", Instant.now(), 2, Instant.now(), java.util.Map.of()));
    when(deployments.deployments()).thenReturn(List.of(chosen));
    var run = platformRun(chosen.id());
    UUID key = UUID.randomUUID();
    when(runs.createPlatform(
            new CalibrationRunRepository.CalibrationTarget(p.rubricVersionId(), p.goldenSetVersionId(), chosen.id()),
            key,
            actor))
        .thenReturn(run);

    var res = controller.create(key, new InstitutionalCalibrationController.RunRequest(chosen.id()));

    assertThat(res.getBody().id()).isEqualTo(run.id());
    verify(deployments, org.mockito.Mockito.never()).calibrationTarget();
    verify(deployments, org.mockito.Mockito.never()).selectForCalibration(any());
  }

  @Test
  void createRejectsAModelThatIsNotACandidate() {
    var p =
        new CalibrationRunRepository.Profile(UUID.randomUUID(), UUID.randomUUID(), Instant.now());
    when(runs.profile(TestOrganization.ID)).thenReturn(Optional.of(p));
    when(deployments.deployments()).thenReturn(List.of());

    assertThatThrownBy(() -> controller.create(UUID.randomUUID(),
            new InstitutionalCalibrationController.RunRequest(UUID.randomUUID())))
        .isInstanceOfSatisfying(CodedException.class, e -> assertThat(e.getMessage())
            .isEqualTo("El modelo elegido no es un candidato de calibración"));
    verify(runs, org.mockito.Mockito.never()).createPlatform(any(), any(), any());
  }

  @Test
  void aRepeatedKeyWithAnotherChosenModelIsRejected() {
    var p =
        new CalibrationRunRepository.Profile(UUID.randomUUID(), UUID.randomUUID(), Instant.now());
    when(runs.profile(TestOrganization.ID)).thenReturn(Optional.of(p));
    var chosen =
        new ProviderCredentialRepository.Deployment(
        new ProviderCredentialRepository.DeploymentIdentity(UUID.randomUUID(), UUID.randomUUID(), "openai", "gpt", "gpt-5"),
        new ProviderCredentialRepository.DeploymentStatus("ACTIVE", Instant.now(), 2, Instant.now(), java.util.Map.of()));
    when(deployments.deployments()).thenReturn(List.of(chosen));
    UUID key = UUID.randomUUID();
    // La clave ya dejó una corrida con otro modelo: el repositorio la devuelve.
    when(runs.createPlatform(any(), any(), any())).thenReturn(platformRun(UUID.randomUUID()));
    var request = new InstitutionalCalibrationController.RunRequest(chosen.id());

    assertThatThrownBy(() -> controller.create(key, request))
        .isInstanceOfSatisfying(CodedException.class, e -> assertThat(e.code())
            .isEqualTo("LLM_IDEMPOTENCY_KEY_REUSED"));
  }

  private static CalibrationRunRepository.Run platformRun(UUID model) {
    return new CalibrationRunRepository.Run(
        new CalibrationRunRepository.RunIdentity(UUID.randomUUID(), null, "PLATFORM"),
        new CalibrationRunRepository.RunProgress("QUEUED", 0),
        new CalibrationRunRepository.RunTargets(UUID.randomUUID(), UUID.randomUUID(), model),
        new CalibrationRunRepository.RunMetrics(null, null),
        new CalibrationRunRepository.RunAudit("MANUAL", Instant.now(), null, null, null, null));
  }

  @Test
  void createFailsWithoutProfile() {
    when(runs.profile(TestOrganization.ID)).thenReturn(Optional.empty());
    assertThatThrownBy(() -> controller.create(UUID.randomUUID(), null))
        .isInstanceOfSatisfying(CodedException.class, e -> assertThat(codeAndStatus(e))
            .isEqualTo("LLM_INSTITUTIONAL_PROFILE_NOT_CONFIGURED:409"))
        .hasMessage("Configure el perfil institucional antes de calibrar");
  }

  @Test
  void createFailsWithoutTarget() {
    var p =
        new CalibrationRunRepository.Profile(UUID.randomUUID(), UUID.randomUUID(), Instant.now());
    when(runs.profile(TestOrganization.ID)).thenReturn(Optional.of(p));
    when(deployments.calibrationTarget()).thenReturn(Optional.empty());
    assertThatThrownBy(() -> controller.create(UUID.randomUUID(), null))
        .isInstanceOfSatisfying(CodedException.class, e -> assertThat(codeAndStatus(e))
            .isEqualTo("LLM_CALIBRATION_TARGET_NOT_SELECTED:409"))
        .hasMessage("Seleccione un modelo candidato para calibrar");
  }

  @Test
  void getReturnsRunDetail() {
    UUID runId = UUID.randomUUID();
    var run =
        new CalibrationRunRepository.Run(
        new CalibrationRunRepository.RunIdentity(runId, null, "PLATFORM"),
        new CalibrationRunRepository.RunProgress("PASSED", 100),
        new CalibrationRunRepository.RunTargets(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()),
        new CalibrationRunRepository.RunMetrics(null, null),
        new CalibrationRunRepository.RunAudit(null, null, null, null, null, null));
    when(runs.byId(runId)).thenReturn(Optional.of(run));
    when(runs.organizationOfRun(runId)).thenReturn(Optional.of(TestOrganization.ID));
    var errors =
        java.util.Map.of(
            ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Dimension.AUTONOMY,
            java.math.BigDecimal.TEN);
    when(runs.dimensionErrors(runId)).thenReturn(errors);
    var detail = controller.get(runId);
    assertThat(detail.run().id()).isEqualTo(run.id());
    assertThat(detail.dimensionErrors()).isEqualTo(errors);
  }

  @Test
  void runDetailAndItsDimensionErrorsUseExactlyTheSnakeCaseKeys() {
    var run = new CalibrationRunRepository.Run(UUID.randomUUID(), "PASSED", 100);
    var response =
        new CalibrationRunResponse(
            run.id(), run.courseId(), run.stage(), run.state(), run.progress(),
            run.rubricVersionId(), run.goldenSetVersionId(), run.modelDeploymentId(),
            run.maeFinal(), run.maxIndividualError(), run.reason(), run.createdAt(),
            run.finishedAt(), run.failureCode(), run.failureDetail(), run.expirationReason());
    var detail =
        new InstitutionalCalibrationController.RunDetail(
            response, Map.of(Dimension.AUTONOMY, BigDecimal.TEN),
            new InstitutionalCalibrationController.EvaluatorPromotionResponse("FAILED", "X", null));
    JsonNode node = new ObjectMapper().registerModule(new JavaTimeModule()).valueToTree(detail);

    assertThat(wireKeys(node)).containsExactlyInAnyOrder("run", "dimension_errors", "evaluator_promotion");
    assertThat(wireKeys(node.path("evaluator_promotion")))
        .containsExactlyInAnyOrder("state", "reason_code", "at");
    assertThat(wireKeys(node.path("run")))
        .containsExactlyInAnyOrder(
            "id", "course_id", "stage", "state", "progress", "rubric_version_id",
            "golden_set_version_id", "model_deployment_id", "mae_final",
            "max_individual_error", "reason", "created_at", "finished_at",
            "failure_code", "failure_detail", "expiration_reason")
        .doesNotContain(
            "courseId", "rubricVersionId", "goldenSetVersionId", "modelDeploymentId",
            "maeFinal", "maxIndividualError", "createdAt", "finishedAt",
            "failureCode", "failureDetail", "expirationReason");
    assertThat(wireKeys(node.path("dimension_errors"))).containsExactly("AUTONOMY");
  }

  private static List<String> wireKeys(JsonNode node) {
    List<String> keys = new ArrayList<>();
    node.fieldNames().forEachRemaining(keys::add);
    return keys;
  }
}
