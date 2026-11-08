package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseMembershipFixtures;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuditRecordPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationReproducibilityPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationRunManagementPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EffectiveRubricConfigurationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GoldenSetReferencePort;
import ar.edu.utn.frc.tup.piv.llm.application.skill.CalibrationSkillProfileSnapshotService;
import com.fasterxml.jackson.databind.ObjectMapper;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.ArgumentMatchers.any;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunView;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationRunService;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseEvaluatorCalibrationService;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;

class CalibrationRunControllerTest {
  @Test
  void authorizesTeacherAndListsCalibrationRuns() {
    var service = mock(CalibrationRunService.class);
    var auth = mock(GoldenSetAuthorization.class);
    var courses = mock(CourseAuthorization.class);
    var controller =
        new CalibrationRunController(
            service, auth, courses, mock(ProviderCredentialRepository.class));

    UUID courseId = UUID.randomUUID();
    HttpHeaders headers = new HttpHeaders();
    CallerIdentity actor = new CallerIdentity("workbench", UUID.randomUUID(), null, null);
    when(auth.requirePermittedUserOrService()).thenReturn(actor);

    UUID runId = UUID.randomUUID();
    when(service.list(courseId))
        .thenReturn(List.of(new CalibrationRunView(runId, "PASSED", 100)));

    var result = controller.list(courseId);

    assertThat(result.items()).hasSize(1);
    assertThat(result.items().get(0).id()).isEqualTo(runId);
    assertThat(result.items().get(0).state()).isEqualTo("PASSED");
    verify(courses).requireCourseTeacher(courseId, actor);
  }

  @Test
  void authorizesTeacherAndCreatesCalibrationRun() {
    var service = mock(CalibrationRunService.class);
    var auth = mock(GoldenSetAuthorization.class);
    var courses = mock(CourseAuthorization.class);
    var deployments = mock(ProviderCredentialRepository.class);
    var controller = new CalibrationRunController(service, auth, courses, deployments);

    UUID courseId = UUID.randomUUID();
    UUID rubricId = UUID.randomUUID();
    UUID goldenId = UUID.randomUUID();
    UUID modelId = UUID.randomUUID();
    UUID key = UUID.randomUUID();
    HttpHeaders headers = new HttpHeaders();
    CallerIdentity actor = new CallerIdentity("workbench", UUID.randomUUID(), null, null);
    when(auth.requirePermittedUserOrService()).thenReturn(actor);
    when(deployments.calibrationTarget())
        .thenReturn(
            java.util.Optional.of(
                new ProviderCredentialRepository.Deployment(
        new ProviderCredentialRepository.DeploymentIdentity(modelId, UUID.randomUUID(), "openai-compatible", "OpenAI de prueba", "gpt-4o-mini"),
        new ProviderCredentialRepository.DeploymentStatus("CANDIDATE", java.time.Instant.now(), 1, java.time.Instant.now(), java.util.Map.of()))));

    UUID runId = UUID.randomUUID();
    when(service.enqueue(any(CalibrationRunService.EnqueueRequest.class)))
        .thenReturn(new CalibrationRunView(runId, "QUEUED", 0));

    var response =
        controller.create(
            courseId, new CalibrationRunController.Request(rubricId, goldenId), key);

    assertThat(response.getStatusCode().value()).isEqualTo(202);
    assertThat(response.getBody().id()).isEqualTo(runId);
    verify(courses).requireCourseMutation(courseId, actor);
  }

  @Test
  void readOnlyProfessorCannotCreateCalibrationRun() {
    var service = mock(CalibrationRunService.class);
    var auth = mock(GoldenSetAuthorization.class);
    var courses = mock(CourseAuthorization.class);
    var deployments = mock(ProviderCredentialRepository.class);
    var controller = new CalibrationRunController(service, auth, courses, deployments);

    UUID courseId = UUID.randomUUID();
    CallerIdentity actor = new CallerIdentity("workbench", UUID.randomUUID(), null, null);
    when(auth.requirePermittedUserOrService()).thenReturn(actor);
    org.mockito.Mockito.doThrow(LlmErrorCode.FORBIDDEN.exception("El actor no tiene permisos de escritura en este curso"))
        .when(courses).requireCourseMutation(courseId, actor);

    org.assertj.core.api.Assertions.assertThatThrownBy(() ->
        controller.create(courseId, new CalibrationRunController.Request(UUID.randomUUID(), UUID.randomUUID()), UUID.randomUUID()))
        .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException.class)
        .hasMessageContaining("El actor no tiene permisos de escritura en este curso");
  }

  @Test
  void cancelRequiresWriteAndReadOnlyTeacherIsForbiddenBeforeTheRunIsRead() {
    var service = mock(CalibrationRunService.class);
    var auth = mock(GoldenSetAuthorization.class);
    var deployments = mock(ProviderCredentialRepository.class);
    var readOnly = new CalibrationRunController(
        service, auth, CourseMembershipFixtures.readOnlyTeacher(), deployments);
    var writer = new CalibrationRunController(
        service, auth, CourseMembershipFixtures.writerTeacher(), deployments);
    UUID courseId = UUID.randomUUID();
    UUID runId = UUID.randomUUID();
    when(auth.requirePermittedUser()).thenReturn(new CallerIdentity("workbench", UUID.randomUUID(), null, null));

    CourseMembershipFixtures.assertWriteForbidden(
        () -> readOnly.cancel(courseId, runId, "req-1", "trace-1"));
    verify(service, never()).get(any(), any());

    assertThatThrownBy(() -> writer.cancel(courseId, runId, "req-1", "trace-1"))
        .isInstanceOfSatisfying(CodedException.class,
            ex -> {
              assertThat(ex.getMessage()).isEqualTo("CALIBRATION_CANCELLATION_UNSUPPORTED");
              assertThat(ex.code()).isEqualTo("CALIBRATION_CANCELLATION_UNSUPPORTED");
            });
  }

  @Test
  void courseEvaluatorIsCalibratedInsteadOfTheGlobalCandidate() {
    var service = mock(CalibrationRunService.class);
    var auth = mock(GoldenSetAuthorization.class);
    var courses = mock(CourseAuthorization.class);
    var deployments = mock(ProviderCredentialRepository.class);
    var evaluators = mock(CourseEvaluatorCalibrationService.class);
    var controller =
        new CalibrationRunController(service, auth, courses, deployments, null, evaluators);
    UUID courseId = UUID.randomUUID();
    UUID courseModel = UUID.randomUUID();
    CallerIdentity actor = new CallerIdentity("workbench", UUID.randomUUID(), null, null);
    when(auth.requirePermittedUserOrService()).thenReturn(actor);
    when(evaluators.courseEvaluator(courseId)).thenReturn(java.util.Optional.of(courseModel));
    when(service.enqueue(any(CalibrationRunService.EnqueueRequest.class)))
        .thenReturn(new CalibrationRunView(UUID.randomUUID(), "QUEUED", 0));

    controller.create(
        courseId,
        new CalibrationRunController.Request(UUID.randomUUID(), UUID.randomUUID()),
        UUID.randomUUID());

    var request = org.mockito.ArgumentCaptor.forClass(CalibrationRunService.EnqueueRequest.class);
    verify(service).enqueue(request.capture());
    assertThat(request.getValue().modelDeploymentId()).isEqualTo(courseModel);
    verify(deployments, never()).calibrationTarget();
  }

  @Test
  void withoutCourseEvaluatorTheGlobalCandidateIsRequired() {
    var service = mock(CalibrationRunService.class);
    var auth = mock(GoldenSetAuthorization.class);
    var courses = mock(CourseAuthorization.class);
    var deployments = mock(ProviderCredentialRepository.class);
    var evaluators = mock(CourseEvaluatorCalibrationService.class);
    var controller =
        new CalibrationRunController(service, auth, courses, deployments, null, evaluators);
    UUID courseId = UUID.randomUUID();
    when(auth.requirePermittedUserOrService())
        .thenReturn(new CallerIdentity("workbench", UUID.randomUUID(), null, null));
    when(evaluators.courseEvaluator(courseId)).thenReturn(java.util.Optional.empty());
    when(deployments.calibrationTarget()).thenReturn(java.util.Optional.empty());
    var request = new CalibrationRunController.Request(UUID.randomUUID(), UUID.randomUUID());
    UUID key = UUID.randomUUID();

    assertThatThrownBy(() -> controller.create(courseId, request, key))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("modelo candidato");
    verify(service, never()).enqueue(any());
  }

  @Test
  void withoutCourseEvaluatorTheEvaluatorInUseIsCalibratedNotTheCandidate() {
    var service = mock(CalibrationRunService.class);
    var auth = mock(GoldenSetAuthorization.class);
    var deployments = mock(ProviderCredentialRepository.class);
    var controller = new CalibrationRunController(service, auth, mock(CourseAuthorization.class),
        deployments, null, mock(CourseEvaluatorCalibrationService.class));
    UUID inUse = UUID.randomUUID();
    when(auth.requirePermittedUserOrService())
        .thenReturn(new CallerIdentity("workbench", UUID.randomUUID(), null, null));
    when(deployments.activeCandidate()).thenReturn(java.util.Optional.of(candidate(inUse)));
    when(deployments.calibrationTarget())
        .thenReturn(java.util.Optional.of(candidate(UUID.randomUUID())));
    when(service.enqueue(any(CalibrationRunService.EnqueueRequest.class))).thenReturn(courseRun(inUse));

    controller.create(UUID.randomUUID(),
        new CalibrationRunController.Request(UUID.randomUUID(), UUID.randomUUID()), UUID.randomUUID());

    var request = org.mockito.ArgumentCaptor.forClass(CalibrationRunService.EnqueueRequest.class);
    verify(service).enqueue(request.capture());
    assertThat(request.getValue().modelDeploymentId()).isEqualTo(inUse);
  }

  @Test
  void theChosenCandidateWinsOverTheCourseEvaluatorAndTheGlobalTarget() {
    var service = mock(CalibrationRunService.class);
    var auth = mock(GoldenSetAuthorization.class);
    var deployments = mock(ProviderCredentialRepository.class);
    var evaluators = mock(CourseEvaluatorCalibrationService.class);
    var controller = new CalibrationRunController(
        service, auth, mock(CourseAuthorization.class), deployments, null, evaluators);
    UUID courseId = UUID.randomUUID();
    UUID chosen = UUID.randomUUID();
    when(auth.requirePermittedUserOrService())
        .thenReturn(new CallerIdentity("workbench", UUID.randomUUID(), null, null));
    when(deployments.deployments()).thenReturn(java.util.List.of(candidate(chosen)));
    when(service.enqueue(any(CalibrationRunService.EnqueueRequest.class))).thenReturn(courseRun(chosen));

    controller.create(courseId,
        new CalibrationRunController.Request(UUID.randomUUID(), UUID.randomUUID(), chosen),
        UUID.randomUUID());

    var request = org.mockito.ArgumentCaptor.forClass(CalibrationRunService.EnqueueRequest.class);
    verify(service).enqueue(request.capture());
    assertThat(request.getValue().modelDeploymentId()).isEqualTo(chosen);
    verify(evaluators, never()).courseEvaluator(any());
    verify(deployments, never()).calibrationTarget();
    verify(deployments, never()).selectForCalibration(any());
  }

  @Test
  void aChosenModelThatIsNotACandidateIsRejected() {
    var service = mock(CalibrationRunService.class);
    var auth = mock(GoldenSetAuthorization.class);
    var deployments = mock(ProviderCredentialRepository.class);
    var controller = new CalibrationRunController(service, auth, mock(CourseAuthorization.class),
        deployments, null, mock(CourseEvaluatorCalibrationService.class));
    when(auth.requirePermittedUserOrService())
        .thenReturn(new CallerIdentity("workbench", UUID.randomUUID(), null, null));
    when(deployments.deployments()).thenReturn(java.util.List.of(candidate(UUID.randomUUID())));
    var request = new CalibrationRunController.Request(
        UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());

    assertThatThrownBy(() -> controller.create(UUID.randomUUID(), request, UUID.randomUUID()))
        .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException.class)
        .hasMessage("El modelo elegido no es un candidato de calibración");
    verify(service, never()).enqueue(any());
  }

  @Test
  void aRepeatedKeyWithAnotherChosenModelIsRejected() {
    var service = mock(CalibrationRunService.class);
    var auth = mock(GoldenSetAuthorization.class);
    var deployments = mock(ProviderCredentialRepository.class);
    var controller = new CalibrationRunController(service, auth, mock(CourseAuthorization.class),
        deployments, null, mock(CourseEvaluatorCalibrationService.class));
    UUID chosen = UUID.randomUUID();
    when(auth.requirePermittedUserOrService())
        .thenReturn(new CallerIdentity("workbench", UUID.randomUUID(), null, null));
    when(deployments.deployments()).thenReturn(java.util.List.of(candidate(chosen)));
    // La clave ya dejó un grupo con otro modelo: el servicio lo devuelve sin crear nada.
    when(service.enqueue(any(CalibrationRunService.EnqueueRequest.class)))
        .thenReturn(courseRun(UUID.randomUUID()));
    var request = new CalibrationRunController.Request(UUID.randomUUID(), UUID.randomUUID(), chosen);

    assertThatThrownBy(() -> controller.create(UUID.randomUUID(), request, UUID.randomUUID()))
        .isInstanceOfSatisfying(ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException.class,
            e -> assertThat(e.code()).isEqualTo("LLM_IDEMPOTENCY_KEY_REUSED"));
  }

  @Test
  void replayingAKeyWithAnotherDeploymentReturnsConflict() {
    var runs = mock(CalibrationRunManagementPort.class);
    var audit = mock(AuditRecordPort.class);
    var artifacts = mock(CalibrationReproducibilityPort.class);
    var snapshots = mock(CalibrationSkillProfileSnapshotService.class);
    var goldenSets = mock(GoldenSetReferencePort.class);
    var rubrics = mock(EffectiveRubricConfigurationPort.class);
    UUID courseId = UUID.randomUUID();
    UUID rubricId = UUID.randomUUID();
    UUID goldenId = UUID.randomUUID();
    UUID existingModel = UUID.randomUUID();
    UUID chosenModel = UUID.randomUUID();
    UUID idempotencyKey = UUID.randomUUID();
    var actor = new CallerIdentity("workbench", UUID.randomUUID(), null, null);
    var existing = new CalibrationRunView(
        new CalibrationRunView.Identity(UUID.randomUUID(), courseId, "COURSE"),
        new CalibrationRunView.Progress("PASSED", 0),
        new CalibrationRunView.Targets(rubricId, goldenId, existingModel),
        new CalibrationRunView.Metrics(null, null),
        new CalibrationRunView.Audit("MANUAL", java.time.Instant.now(), null, null, null, null));
    when(goldenSets.countCases(goldenId)).thenReturn(3);
    when(goldenSets.hasCompleteReferenceScores(eq(goldenId), anyList())).thenReturn(true);
    when(rubrics.effectiveDimensions(rubricId)).thenReturn(List.of());
    when(runs.createStability(eq(courseId), any(), eq(idempotencyKey), any(), anyList()))
        .thenReturn(List.of(existing));
    // El constructor no es público: se instancia el servicio real sin tocar main.
    var service = (CalibrationRunService) org.springframework.beans.BeanUtils
        .instantiateClass(CalibrationRunService.class.getDeclaredConstructors()[0],
            runs, artifacts, audit, new ObjectMapper(), goldenSets, rubrics, snapshots);
    var auth = mock(GoldenSetAuthorization.class);
    var deployments = mock(ProviderCredentialRepository.class);
    var controller = new CalibrationRunController(service, auth, mock(CourseAuthorization.class),
        deployments, null, mock(CourseEvaluatorCalibrationService.class));
    when(auth.requirePermittedUserOrService()).thenReturn(actor);
    when(deployments.deployments()).thenReturn(List.of(candidate(chosenModel)));
    var request = new CalibrationRunController.Request(rubricId, goldenId, chosenModel);

    assertThatThrownBy(() -> controller.create(courseId, request, idempotencyKey))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo("LLM_IDEMPOTENCY_KEY_REUSED"));
    verify(snapshots, never()).capture(any());
    verify(runs, never()).bindEffectiveProfile(any(), any());
    verify(audit, never()).record(any(), any(), any(), any(), any());
  }

  private static CalibrationRunView courseRun(UUID model) {
    return new CalibrationRunView(
        new CalibrationRunView.Identity(UUID.randomUUID(), UUID.randomUUID(), "COURSE"),
        new CalibrationRunView.Progress("QUEUED", 0),
        new CalibrationRunView.Targets(UUID.randomUUID(), UUID.randomUUID(), model),
        new CalibrationRunView.Metrics(null, null),
        new CalibrationRunView.Audit("MANUAL", java.time.Instant.now(), null, null, null, null));
  }

  private static ProviderCredentialRepository.Deployment candidate(UUID id) {
    return new ProviderCredentialRepository.Deployment(
        new ProviderCredentialRepository.DeploymentIdentity(
            id, UUID.randomUUID(), "openai", "gpt", "gpt-5"),
        new ProviderCredentialRepository.DeploymentStatus(
            "ACTIVE", java.time.Instant.now(), 1, java.time.Instant.now(), java.util.Map.of()));
  }
}
