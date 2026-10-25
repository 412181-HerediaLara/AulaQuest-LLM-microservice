package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.DeploymentVerificationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorDeploymentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillSafetyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillSnapshotPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.HistoricalCalibrationPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.ActiveCalibration;
import ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillSnapshot;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class HistoricalCalibrationActivationServiceTest {

  private HistoricalCalibrationPort historicalCalibrationPort;
  private CalibrationWorkflowService calibrationWorkflowService;
  private EvaluatorDeploymentPort evaluatorDeploymentPort;
  private DeploymentVerificationPort deploymentVerificationPort;
  private SkillSafetyPort skillSafetyPort;
  private SkillSnapshotPort skillSnapshotPort;

  private HistoricalCalibrationActivationService service;

  private final UUID courseId = UUID.randomUUID();
  private final UUID runId = UUID.randomUUID();
  private final UUID deploymentId = UUID.randomUUID();
  private final CallerIdentity teacherActor =
      new CallerIdentity("courses-service", UUID.randomUUID(), "req-42", "00-trace-42");

  @BeforeEach
  void setUp() {
    historicalCalibrationPort = mock(HistoricalCalibrationPort.class);
    calibrationWorkflowService = mock(CalibrationWorkflowService.class);
    evaluatorDeploymentPort = mock(EvaluatorDeploymentPort.class);
    deploymentVerificationPort = mock(DeploymentVerificationPort.class);
    skillSafetyPort = mock(SkillSafetyPort.class);
    skillSnapshotPort = mock(SkillSnapshotPort.class);

    service = new HistoricalCalibrationActivationService(
        historicalCalibrationPort,
        calibrationWorkflowService,
        evaluatorDeploymentPort,
        deploymentVerificationPort,
        skillSafetyPort,
        skillSnapshotPort);
  }

  @Test
  @DisplayName("Reactivación exitosa: corrida PASSED, deployment coincide con activo, skills seguras -> activa y retorna")
  void reactivate_success() {
    HistoricalCalibrationPort.HistoricalRun run = mockRun(runId, courseId, "PASSED", deploymentId);
    when(historicalCalibrationPort.findHistoricalRun(courseId, runId)).thenReturn(Optional.of(run));

    ModelDeploymentSummary activeEvaluator =
        new ModelDeploymentSummary(deploymentId, "provider-a", "model-a", "v1", "ENABLED");
    when(evaluatorDeploymentPort.resolveActiveEvaluator()).thenReturn(Optional.of(activeEvaluator));
    when(evaluatorDeploymentPort.resolveDeployment(deploymentId)).thenReturn(Optional.of(activeEvaluator));
    when(deploymentVerificationPort.observe(deploymentId)).thenReturn(Optional.of(observed("fp-live")));

    UUID skillVersionId = UUID.randomUUID();
    SkillSnapshot snapshot = new SkillSnapshot(
        UUID.randomUUID(), runId, skillVersionId, "prompt-skill", 1, "Prompt", "content", "hash", 1, Instant.now());
    when(skillSnapshotPort.findSnapshots(runId)).thenReturn(List.of(snapshot));
    when(skillSafetyPort.isSkillSafe(skillVersionId)).thenReturn(true);

    ActiveCalibration expectedActive = new ActiveCalibration(courseId, runId, OffsetDateTime.now());
    when(historicalCalibrationPort.activeCalibration(courseId))
        .thenReturn(Optional.of(expectedActive));

    ActiveCalibration result = service.reactivateHistoricalCalibration(
        courseId, runId, "Reactivar calibración histórica para cohorte", teacherActor,
        new VerificationPolicyService.RequestContext("req-42", "00-trace-42"));

    assertThat(result).isNotNull();
    assertThat(result.calibrationRunId()).isEqualTo(runId);
    assertThat(result.courseId()).isEqualTo(courseId);

    verify(calibrationWorkflowService).activate(courseId, runId,
        new CallerIdentity(teacherActor.serviceId(), teacherActor.delegatedUserId(),
            "req-42", "00-trace-42"));
  }

  @Test
  @DisplayName("Reactivación rechazada con 400 MANUAL_VERIFICATION_REASON_REQUIRED si el motivo está vacío")
  void reactivate_failsWhenReasonBlank() {
    assertThatThrownBy(() -> service.reactivateHistoricalCalibration(courseId, runId, "   ", teacherActor, context()))
        .isInstanceOfSatisfying(CodedException.class,
        error -> assertCoded(error, "MANUAL_VERIFICATION_REASON_REQUIRED", HttpStatus.BAD_REQUEST));

    verify(calibrationWorkflowService, never()).activate(any(), any(), any());
  }

  @Test
  @DisplayName("Reactivación rechazada con 409 HISTORICAL_CALIBRATION_NOT_REACTIVATABLE si corrida no existe")
  void reactivate_failsWhenRunNotFound() {
    when(historicalCalibrationPort.findHistoricalRun(courseId, runId)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.reactivateHistoricalCalibration(
        courseId, runId, "Motivo válido", teacherActor, context()))
        .isInstanceOfSatisfying(CodedException.class,
        error -> assertCoded(error, "HISTORICAL_CALIBRATION_NOT_REACTIVATABLE", HttpStatus.CONFLICT));

    verify(calibrationWorkflowService, never()).activate(any(), any(), any());
  }

  @Test
  @DisplayName("Reactivación rechazada con 409 HISTORICAL_CALIBRATION_NOT_REACTIVATABLE si corrida es FAILED")
  void reactivate_failsWhenRunFailed() {
    HistoricalCalibrationPort.HistoricalRun run = mockRun(runId, courseId, "FAILED", deploymentId);
    when(historicalCalibrationPort.findHistoricalRun(courseId, runId)).thenReturn(Optional.of(run));

    assertThatThrownBy(() -> service.reactivateHistoricalCalibration(
        courseId, runId, "Motivo válido", teacherActor, context()))
        .isInstanceOfSatisfying(CodedException.class,
        error -> assertCoded(error, "HISTORICAL_CALIBRATION_NOT_REACTIVATABLE", HttpStatus.CONFLICT));

    verify(calibrationWorkflowService, never()).activate(any(), any(), any());
  }

  @Test
  @DisplayName("Reactivación rechazada con 409 HISTORICAL_CALIBRATION_NOT_REACTIVATABLE si corrida es CANCELLED")
  void reactivate_failsWhenRunCancelled() {
    HistoricalCalibrationPort.HistoricalRun run = mockRun(runId, courseId, "CANCELLED", deploymentId);
    when(historicalCalibrationPort.findHistoricalRun(courseId, runId)).thenReturn(Optional.of(run));

    assertThatThrownBy(() -> service.reactivateHistoricalCalibration(
        courseId, runId, "Motivo válido", teacherActor, context()))
        .isInstanceOfSatisfying(CodedException.class,
        error -> assertCoded(error, "HISTORICAL_CALIBRATION_NOT_REACTIVATABLE", HttpStatus.CONFLICT));

    verify(calibrationWorkflowService, never()).activate(any(), any(), any());
  }

  @Test
  @DisplayName("Reactivación rechazada con 422 REACTIVATION_PRECONDITION_FAILED si no hay evaluador activo")
  void reactivate_failsWhenNoActiveEvaluator() {
    HistoricalCalibrationPort.HistoricalRun run = mockRun(runId, courseId, "PASSED", deploymentId);
    when(historicalCalibrationPort.findHistoricalRun(courseId, runId)).thenReturn(Optional.of(run));
    when(evaluatorDeploymentPort.resolveActiveEvaluator()).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.reactivateHistoricalCalibration(
        courseId, runId, "Motivo válido", teacherActor, context()))
        .isInstanceOfSatisfying(CodedException.class,
        error -> assertCoded(error, "REACTIVATION_PRECONDITION_FAILED", HttpStatus.UNPROCESSABLE_ENTITY));

    verify(calibrationWorkflowService, never()).activate(any(), any(), any());
  }

  @Test
  @DisplayName("Reactivación rechazada con 422 REACTIVATION_PRECONDITION_FAILED si deployment activo difiere del histórico")
  void reactivate_failsWhenActiveDeploymentDiffers() {
    HistoricalCalibrationPort.HistoricalRun run = mockRun(runId, courseId, "PASSED", deploymentId);
    when(historicalCalibrationPort.findHistoricalRun(courseId, runId)).thenReturn(Optional.of(run));

    UUID differentDeploymentId = UUID.randomUUID();
    ModelDeploymentSummary differentActive =
        new ModelDeploymentSummary(differentDeploymentId, "provider-b", "model-b", "v2", "ENABLED");
    when(evaluatorDeploymentPort.resolveActiveEvaluator()).thenReturn(Optional.of(differentActive));

    assertThatThrownBy(() -> service.reactivateHistoricalCalibration(
        courseId, runId, "Motivo válido", teacherActor, context()))
        .isInstanceOfSatisfying(CodedException.class,
        error -> assertCoded(error, "REACTIVATION_PRECONDITION_FAILED", HttpStatus.UNPROCESSABLE_ENTITY));

    verify(calibrationWorkflowService, never()).activate(any(), any(), any());
  }

  @Test
  @DisplayName("Reactivación rechazada con 422 REACTIVATION_PRECONDITION_FAILED si la skill está deshabilitada o insegura (D-141)")
  void reactivate_failsWhenSkillUnsafe() {
    HistoricalCalibrationPort.HistoricalRun run = mockRun(runId, courseId, "PASSED", deploymentId);
    when(historicalCalibrationPort.findHistoricalRun(courseId, runId)).thenReturn(Optional.of(run));

    ModelDeploymentSummary activeEvaluator =
        new ModelDeploymentSummary(deploymentId, "provider-a", "model-a", "v1", "ENABLED");
    when(evaluatorDeploymentPort.resolveActiveEvaluator()).thenReturn(Optional.of(activeEvaluator));
    when(evaluatorDeploymentPort.resolveDeployment(deploymentId)).thenReturn(Optional.of(activeEvaluator));
    when(deploymentVerificationPort.observe(deploymentId)).thenReturn(Optional.of(observed("fp-live")));

    UUID skillVersionId = UUID.randomUUID();
    SkillSnapshot snapshot = new SkillSnapshot(
        UUID.randomUUID(), runId, skillVersionId, "compromised-skill", 1, "Compromised", "content", "hash", 1, Instant.now());
    when(skillSnapshotPort.findSnapshots(runId)).thenReturn(List.of(snapshot));

    // Skill marcada como insegura
    when(skillSafetyPort.isSkillSafe(skillVersionId)).thenReturn(false);

    assertThatThrownBy(() -> service.reactivateHistoricalCalibration(
        courseId, runId, "Motivo válido", teacherActor, context()))
        .isInstanceOfSatisfying(CodedException.class,
        error -> assertCoded(error, "REACTIVATION_PRECONDITION_FAILED", HttpStatus.UNPROCESSABLE_ENTITY));

    verify(calibrationWorkflowService, never()).activate(any(), any(), any());
  }

  @Test
  @DisplayName("Reactivación rechazada con 422 si modelo o versión difieren del activo")
  void reactivate_failsWhenDeploymentConfigDiffers() {
    HistoricalCalibrationPort.HistoricalRun run = mockRun(runId, courseId, "PASSED", deploymentId);
    when(historicalCalibrationPort.findHistoricalRun(courseId, runId)).thenReturn(Optional.of(run));

    ModelDeploymentSummary activeEvaluator =
        new ModelDeploymentSummary(deploymentId, "provider-a", "model-a", "v1", "ENABLED");
    when(evaluatorDeploymentPort.resolveActiveEvaluator()).thenReturn(Optional.of(activeEvaluator));

    ModelDeploymentSummary differentConfig =
        new ModelDeploymentSummary(deploymentId, "provider-a", "model-a", "v2-modified", "ENABLED");
    when(evaluatorDeploymentPort.resolveDeployment(deploymentId)).thenReturn(Optional.of(differentConfig));

    assertThatThrownBy(() -> service.reactivateHistoricalCalibration(
        courseId, runId, "Motivo válido", teacherActor, context()))
        .isInstanceOfSatisfying(CodedException.class,
        error -> assertCoded(error, "REACTIVATION_PRECONDITION_FAILED", HttpStatus.UNPROCESSABLE_ENTITY));
  }

  @Test
  @DisplayName("Reactivación rechazada con 422 si fingerprint observado está en blanco")
  void reactivate_failsWhenFingerprintBlank() {
    HistoricalCalibrationPort.HistoricalRun run = mockRun(runId, courseId, "PASSED", deploymentId);
    when(historicalCalibrationPort.findHistoricalRun(courseId, runId)).thenReturn(Optional.of(run));

    ModelDeploymentSummary activeEvaluator =
        new ModelDeploymentSummary(deploymentId, "provider-a", "model-a", "v1", "ENABLED");
    when(evaluatorDeploymentPort.resolveActiveEvaluator()).thenReturn(Optional.of(activeEvaluator));
    when(evaluatorDeploymentPort.resolveDeployment(deploymentId)).thenReturn(Optional.of(activeEvaluator));

    DeploymentVerificationPort.ObservedDeployment observed =
        new DeploymentVerificationPort.ObservedDeployment(deploymentId, "  ", "provider-a", "model-a", "v1");
    when(deploymentVerificationPort.observe(deploymentId)).thenReturn(Optional.of(observed));

    assertThatThrownBy(() -> service.reactivateHistoricalCalibration(
        courseId, runId, "Motivo válido", teacherActor, context()))
        .isInstanceOfSatisfying(CodedException.class,
        error -> assertCoded(error, "REACTIVATION_PRECONDITION_FAILED", HttpStatus.UNPROCESSABLE_ENTITY));
  }

  @Test
  @DisplayName("Reactivación rechazada si no se puede comparar el fingerprint")
  void reactivate_failsWhenFingerprintIsMissing() {
    HistoricalCalibrationPort.HistoricalRun run = mockRun(runId, courseId, "PASSED", deploymentId);
    when(historicalCalibrationPort.findHistoricalRun(courseId, runId)).thenReturn(Optional.of(run));
    ModelDeploymentSummary activeEvaluator =
        new ModelDeploymentSummary(deploymentId, "provider-a", "model-a", "v1", "ENABLED");
    when(evaluatorDeploymentPort.resolveActiveEvaluator()).thenReturn(Optional.of(activeEvaluator));
    when(evaluatorDeploymentPort.resolveDeployment(deploymentId)).thenReturn(Optional.of(activeEvaluator));
    when(deploymentVerificationPort.observe(deploymentId)).thenReturn(Optional.of(observed(null)));

    assertThatThrownBy(() -> service.reactivateHistoricalCalibration(
        courseId, runId, "Motivo válido", teacherActor, context()))
        .isInstanceOfSatisfying(CodedException.class,
        error -> assertCoded(error, "REACTIVATION_PRECONDITION_FAILED", HttpStatus.UNPROCESSABLE_ENTITY));
  }

  @Test
  @DisplayName("Reactivación falla con 409 CALIBRATION_ACTIVATION_CONFLICT si no se encuentra calibración activa post-activación")
  void reactivate_failsWhenActiveCalibrationNotFoundPostActivation() {
    HistoricalCalibrationPort.HistoricalRun run = mockRun(runId, courseId, "PASSED", deploymentId);
    when(historicalCalibrationPort.findHistoricalRun(courseId, runId)).thenReturn(Optional.of(run));

    ModelDeploymentSummary activeEvaluator =
        new ModelDeploymentSummary(deploymentId, "provider-a", "model-a", "v1", "ENABLED");
    when(evaluatorDeploymentPort.resolveActiveEvaluator()).thenReturn(Optional.of(activeEvaluator));
    when(evaluatorDeploymentPort.resolveDeployment(deploymentId)).thenReturn(Optional.of(activeEvaluator));
    when(deploymentVerificationPort.observe(deploymentId)).thenReturn(Optional.of(observed("fp-live")));
    when(skillSnapshotPort.findSnapshots(runId)).thenReturn(List.of());

    when(historicalCalibrationPort.activeCalibration(courseId)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.reactivateHistoricalCalibration(
        courseId, runId, "Motivo válido", teacherActor, context()))
        .isInstanceOfSatisfying(CodedException.class,
        error -> assertCoded(error, "CALIBRATION_ACTIVATION_CONFLICT", HttpStatus.CONFLICT));
  }

  private HistoricalCalibrationPort.HistoricalRun mockRun(UUID id, UUID course, String state, UUID modelDepId) {
    return new HistoricalCalibrationPort.HistoricalRun(id, course, state, modelDepId, "fp-live");
  }
  private DeploymentVerificationPort.ObservedDeployment observed(String fingerprint) {
    return new DeploymentVerificationPort.ObservedDeployment(
        deploymentId, fingerprint, "provider-a", "model-a", "v1");
  }

  private VerificationPolicyService.RequestContext context() {
    return new VerificationPolicyService.RequestContext("req-42", "00-trace-42");
  }


  @Test
  @DisplayName("La falla codificada lleva courseId y runId como params")
  void reactivate_failureCarriesCourseAndRunParams() {
    assertThatThrownBy(() -> service.reactivateHistoricalCalibration(courseId, runId, " ", teacherActor, context()))
        .isInstanceOfSatisfying(CodedException.class, error -> {
          assertThat(error.params()).containsEntry("courseId", courseId).containsEntry("runId", runId);
          assertThat(error.getMessage()).isEqualTo("La operación de verificación de calibración no pudo completarse.");
        });
  }

  private static void assertCoded(CodedException error, String code, HttpStatus status) {
    assertThat(error.code()).isEqualTo(code);
    assertThat(LlmErrorCode.statusOf(error)).isEqualTo(status);
  }
}
