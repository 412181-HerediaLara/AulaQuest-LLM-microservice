package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import static ar.edu.utn.frc.tup.piv.llm.application.service.RecordingTransactionManager.creation;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.CalibrationActivationController.ActivationInput;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.CalibrationRunController.Request;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.CourseGoldenSetController.CreateGoldenSetDraft;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.CourseGoldenSetController.GoldenSetPage;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.goldenset.GoldenSetCaseInputRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.goldenset.GoldenSetDetailResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.InstitutionalCalibrationController.ProfileRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.RubricController.CreateFromTemplateRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.RubricController.RubricPage;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.RubricTemplateController.TemplatePage;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rubric.RubricInputRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rubric.RubricVersionResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationRunRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationAuditPort;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.CalibrationRunRepository.Profile;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunView;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationStabilityGroup;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository.Deployment;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository.DeploymentIdentity;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository.DeploymentStatus;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationIdempotencyPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationActivationPreviewService;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationActivationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationMigrationConfirmation;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationRunService;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseEvaluationStatusService;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseGoldenSetService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.RubricInput;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.RubricVersion;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricPublicationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricTemplateService;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Dimension;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.ActiveCalibration;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.CalibrationMigrationPreview;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.CourseGoldenSetVersion;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.CourseGoldenSetView;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetCaseInput;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetCaseSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetDetail;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;

class AdminControllersCoverageTest {

  private static CallerIdentity actor() {
    return new CallerIdentity("lms", UUID.randomUUID(), "req-1", null);
  }

  private static HttpHeaders headers() {
    return new HttpHeaders();
  }

  private static RubricVersion version() {
    return new RubricVersion(
        UUID.randomUUID(), UUID.randomUUID(), 1, "Rúbrica", "DRAFT", 1L, null, List.of());
  }

  private static CalibrationRunRepository.Run run() {
    return new CalibrationRunRepository.Run(UUID.randomUUID(), "RUNNING", 0);
  }

  private static CalibrationRunView runView() {
    return new CalibrationRunView(UUID.randomUUID(), "RUNNING", 0);
  }

  // ---------------------------------------------------------------------------
  // CourseGoldenSetController
  // ---------------------------------------------------------------------------

  @Test
  void courseGoldenSetCopyFromBaseReturnsCreatedWithUri() {
    var service = mock(CourseGoldenSetService.class);
    var controller = goldenSetController(service, auth(), courseAuth());
    UUID course = UUID.randomUUID();
    UUID versionId = UUID.randomUUID();
    when(service.copyFromPublishedBase(any(UUID.class), any(UUID.class), any(CallerIdentity.class)))
        .thenReturn(new CourseGoldenSetVersion(versionId, UUID.randomUUID(), 1, "DRAFT", null));

    var response = controller.copyFromBase(course, UUID.randomUUID());

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    assertThat(response.getBody().id()).isEqualTo(versionId);
    assertThat(response.getHeaders().getLocation().toString())
        .contains("/courses/" + course + "/golden-sets/" + versionId);
  }

  @Test
  void courseGoldenSetListReturnsThePage() {
    var service = mock(CourseGoldenSetService.class);
    var controller = goldenSetController(service, auth(), courseAuth());
    when(service.list(any(UUID.class)))
        .thenReturn(
            List.of(
                new CourseGoldenSetView(
                    UUID.randomUUID(), UUID.randomUUID(), "Golden", 1, "DRAFT", null, List.of())));

    GoldenSetPage page = controller.list(UUID.randomUUID());

    assertThat(page.items()).hasSize(1);
  }

  @Test
  void courseGoldenSetCreateReturnsCreated() {
    var service = mock(CourseGoldenSetService.class);
    var controller = goldenSetController(service, auth(), courseAuth());
    UUID versionId = UUID.randomUUID();
    when(service.createDraft(any(UUID.class), any(String.class), any(CallerIdentity.class)))
        .thenReturn(new CourseGoldenSetVersion(versionId, UUID.randomUUID(), 1, "DRAFT", null));

    var response =
        controller.create(UUID.randomUUID(), new CreateGoldenSetDraft("Borrador"));

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    assertThat(response.getBody().id()).isEqualTo(versionId);
  }

  @Test
  void courseGoldenSetAddCaseReturnsCreated() throws Exception {
    var service = mock(CourseGoldenSetService.class);
    var controller = goldenSetController(service, auth(), courseAuth());
    UUID caseId = UUID.randomUUID();
    when(service.addCase(
            any(UUID.class),
            any(UUID.class),
            any(GoldenSetCaseInput.class),
            any(CallerIdentity.class)))
        .thenReturn(new GoldenSetCaseSummary(caseId, 3, "alumno", "DRAFT"));

    var response = controller.addCase(UUID.randomUUID(), UUID.randomUUID(), caseInput());

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    assertThat(response.getBody().id()).isEqualTo(caseId);
  }

  @Test
  void courseGoldenSetGetReturnsTheDetail() {
    var service = mock(CourseGoldenSetService.class);
    var controller = goldenSetController(service, auth(), courseAuth());
    when(service.get(any(UUID.class), any(UUID.class)))
        .thenReturn(
            new GoldenSetDetail(
                UUID.randomUUID(), UUID.randomUUID(), "Golden", 1, "DRAFT", null, List.of()));

    GoldenSetDetailResponse detail = controller.get(UUID.randomUUID(), UUID.randomUUID());

    assertThat(detail.name()).isEqualTo("Golden");
  }

  @Test
  void courseGoldenSetUpdateCaseReturnsTheSummary() throws Exception {
    var service = mock(CourseGoldenSetService.class);
    var controller = goldenSetController(service, auth(), courseAuth());
    UUID caseId = UUID.randomUUID();
    when(service.updateCase(
            any(UUID.class),
            any(UUID.class),
            any(UUID.class),
            any(GoldenSetCaseInput.class),
            any(CallerIdentity.class)))
        .thenReturn(new GoldenSetCaseSummary(caseId, 2, "alumno", "DRAFT"));

    var summary =
        controller.updateCase(UUID.randomUUID(), UUID.randomUUID(), caseId, caseInput());

    assertThat(summary.id()).isEqualTo(caseId);
    assertThat(summary.order()).isEqualTo(2);
  }

  @Test
  void courseGoldenSetPublishReturnsOk() {
    var service = mock(CourseGoldenSetService.class);
    var controller = goldenSetController(service, auth(), courseAuth());

    var response = controller.publish(UUID.randomUUID(), UUID.randomUUID());

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
  }

  @Test
  void courseGoldenSetCreateNextVersionReturnsCreated() {
    var service = mock(CourseGoldenSetService.class);
    var controller = goldenSetController(service, auth(), courseAuth());
    UUID versionId = UUID.randomUUID();
    when(service.createNextVersion(any(UUID.class), any(UUID.class), any(CallerIdentity.class)))
        .thenReturn(new CourseGoldenSetVersion(versionId, UUID.randomUUID(), 2, "DRAFT", null));

    var response = controller.createNextVersion(UUID.randomUUID(), UUID.randomUUID(), null);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    assertThat(response.getBody().version()).isEqualTo(2);
  }

  @Test
  void courseGoldenSetDeleteUnusedDraftReturnsNoContent() {
    var service = mock(CourseGoldenSetService.class);
    var controller = goldenSetController(service, auth(), courseAuth());

    var response = controller.deleteUnusedDraft(UUID.randomUUID(), UUID.randomUUID());

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
  }

  // ---------------------------------------------------------------------------
  // InstitutionalCalibrationController
  // ---------------------------------------------------------------------------

  @Test
  void institutionalProfileReturnsItWhenConfigured() {
    var runs = mock(CalibrationRunRepository.class);
    var controller =
        new InstitutionalCalibrationController(
            runs, mock(ProviderCredentialRepository.class), auth(), mock(CalibrationAuditPort.class), TestOrganization.scope());
    when(runs.profile(TestOrganization.ID))
        .thenReturn(Optional.of(new Profile(UUID.randomUUID(), UUID.randomUUID(), Instant.now())));

    var profile = controller.profile();

    assertThat(profile.goldenSetVersionId()).isNotNull();
  }

  @Test
  void institutionalProfileThrowsWhenMissing() {
    var runs = mock(CalibrationRunRepository.class);
    var controller =
        new InstitutionalCalibrationController(
            runs, mock(ProviderCredentialRepository.class), auth(), mock(CalibrationAuditPort.class), TestOrganization.scope());
    when(runs.profile(TestOrganization.ID)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> controller.profile())
        .isInstanceOfSatisfying(
            CodedException.class,
            e -> assertThat(e.code() + ":" + LlmErrorCode.statusOf(e).value()).isEqualTo("LLM_INSTITUTIONAL_PROFILE_NOT_CONFIGURED:409"))
        .hasMessageContaining("No hay perfil institucional");
  }

  @Test
  void institutionalConfigurePersistsTheProfile() {
    var runs = mock(CalibrationRunRepository.class);
    var controller =
        new InstitutionalCalibrationController(
            runs, mock(ProviderCredentialRepository.class), auth(), mock(CalibrationAuditPort.class), TestOrganization.scope());
    UUID golden = UUID.randomUUID();
    UUID rubric = UUID.randomUUID();

    controller.configure(new ProfileRequest(golden, rubric));
  }

  @Test
  void institutionalListReturnsThePlatformRuns() {
    var runs = mock(CalibrationRunRepository.class);
    var controller =
        new InstitutionalCalibrationController(
            runs, mock(ProviderCredentialRepository.class), auth(), mock(CalibrationAuditPort.class), TestOrganization.scope());
    when(runs.listPlatform(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID)).thenReturn(List.of(run()));

    var page = controller.list(null, null);

    assertThat(page.items()).hasSize(1);
  }

  @Test
  void institutionalCreateReturnsAccepted() {
    var runs = mock(CalibrationRunRepository.class);
    var deployments = mock(ProviderCredentialRepository.class);
    var controller = new InstitutionalCalibrationController(runs, deployments, auth(), mock(CalibrationAuditPort.class), TestOrganization.scope());
    when(runs.profile(TestOrganization.ID))
        .thenReturn(Optional.of(new Profile(UUID.randomUUID(), UUID.randomUUID(), Instant.now())));
    when(deployments.calibrationTarget()).thenReturn(Optional.of(deployment()));
    when(runs.createPlatform(any(CalibrationRunRepository.CalibrationTarget.class), any(UUID.class), any(UUID.class)))
        .thenReturn(run());

    var response = controller.create(UUID.randomUUID(), null);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
  }

  @Test
  void institutionalCreateThrowsWithoutConfiguredProfile() {
    var runs = mock(CalibrationRunRepository.class);
    var controller =
        new InstitutionalCalibrationController(
            runs, mock(ProviderCredentialRepository.class), auth(), mock(CalibrationAuditPort.class), TestOrganization.scope());
    when(runs.profile(TestOrganization.ID)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> controller.create(UUID.randomUUID(), null))
        .isInstanceOfSatisfying(
            CodedException.class,
            e -> assertThat(e.code() + ":" + LlmErrorCode.statusOf(e).value()).isEqualTo("LLM_INSTITUTIONAL_PROFILE_NOT_CONFIGURED:409"))
        .hasMessageContaining("Configure el perfil institucional");
  }

  @Test
  void institutionalCreateThrowsWithoutCandidateModel() {
    var runs = mock(CalibrationRunRepository.class);
    var deployments = mock(ProviderCredentialRepository.class);
    var controller = new InstitutionalCalibrationController(runs, deployments, auth(), mock(CalibrationAuditPort.class), TestOrganization.scope());
    when(runs.profile(TestOrganization.ID))
        .thenReturn(Optional.of(new Profile(UUID.randomUUID(), UUID.randomUUID(), Instant.now())));
    when(deployments.calibrationTarget()).thenReturn(Optional.empty());

    assertThatThrownBy(() -> controller.create(UUID.randomUUID(), null))
        .isInstanceOfSatisfying(
            CodedException.class,
            e -> assertThat(e.code() + ":" + LlmErrorCode.statusOf(e).value()).isEqualTo("LLM_CALIBRATION_TARGET_NOT_SELECTED:409"))
        .hasMessageContaining("modelo candidato");
  }

  @Test
  void institutionalGetReturnsRunDetail() {
    var runs = mock(CalibrationRunRepository.class);
    var controller =
        new InstitutionalCalibrationController(
            runs, mock(ProviderCredentialRepository.class), auth(), mock(CalibrationAuditPort.class), TestOrganization.scope());
    UUID runId = UUID.randomUUID();
    var theRun = run();
    when(runs.organizationOfRun(runId)).thenReturn(Optional.of(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID));
    when(runs.byId(runId))
        .thenReturn(
            Optional.of(
                new CalibrationRunRepository.Run(
        new CalibrationRunRepository.RunIdentity(runId, theRun.courseId(), "PLATFORM"),
        new CalibrationRunRepository.RunProgress(theRun.state(), theRun.progress()),
        new CalibrationRunRepository.RunTargets(theRun.rubricVersionId(), theRun.goldenSetVersionId(), theRun.modelDeploymentId()),
        new CalibrationRunRepository.RunMetrics(theRun.maeFinal(), theRun.maxIndividualError()),
        new CalibrationRunRepository.RunAudit(theRun.reason(), theRun.createdAt(), theRun.finishedAt(), theRun.failureCode(), theRun.failureDetail(), theRun.expirationReason()))));
    when(runs.dimensionErrors(runId)).thenReturn(Map.of());

    var detail = controller.get(runId);

    assertThat(detail.run().id()).isEqualTo(runId);
  }

  // El rastro del evaluador sale de la auditoría en toda corrida: una activación
  // sin reasignar es ACTIVATED, y una corrida que aprobó y después venció lo conserva.
  @Test
  void institutionalRunDetailReportsTheEvaluatorTraceOfTheRun() {
    var runs = mock(CalibrationRunRepository.class);
    var audit = mock(CalibrationAuditPort.class);
    var controller = new InstitutionalCalibrationController(
        runs, mock(ProviderCredentialRepository.class), auth(), audit, TestOrganization.scope());
    UUID activated = UUID.randomUUID();
    UUID expired = UUID.randomUUID();
    UUID passedWithoutTrace = UUID.randomUUID();
    UUID failed = UUID.randomUUID();
    stubPlatformRun(runs, activated, "PASSED");
    stubPlatformRun(runs, expired, "EXPIRED");
    stubPlatformRun(runs, passedWithoutTrace, "PASSED");
    stubPlatformRun(runs, failed, "FAILED");
    Instant at = Instant.parse("2026-10-24T10:00:00Z");
    when(audit.lastEvaluatorPromotion(activated))
        .thenReturn(Optional.of(promotionEvent(activated, "EVALUATOR_ACTIVATED", null, at)));
    when(audit.lastEvaluatorPromotion(expired)).thenReturn(Optional.of(
        promotionEvent(expired, "EVALUATOR_PROMOTION_FAILED", "LLM_CANDIDATE_NOT_ACTIVATABLE", at)));
    when(audit.lastEvaluatorPromotion(passedWithoutTrace)).thenReturn(Optional.empty());
    when(audit.lastEvaluatorPromotion(failed)).thenReturn(Optional.empty());

    assertThat(controller.get(activated).evaluatorPromotion().state()).isEqualTo("ACTIVATED");
    assertThat(controller.get(activated).evaluatorPromotion().at()).isEqualTo(at);
    var expiredTrace = controller.get(expired).evaluatorPromotion();
    assertThat(expiredTrace.state()).isEqualTo("FAILED");
    assertThat(expiredTrace.reasonCode()).isEqualTo("LLM_CANDIDATE_NOT_ACTIVATABLE");
    assertThat(controller.get(passedWithoutTrace).evaluatorPromotion().state()).isEqualTo("NONE");
    assertThat(controller.get(failed).evaluatorPromotion()).isNull();
  }

  private static void stubPlatformRun(CalibrationRunRepository runs, UUID runId, String state) {
    when(runs.organizationOfRun(runId)).thenReturn(Optional.of(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID));
    when(runs.byId(runId)).thenReturn(Optional.of(new CalibrationRunRepository.Run(
        new CalibrationRunRepository.RunIdentity(runId, null, "PLATFORM"),
        new CalibrationRunRepository.RunProgress(state, 100),
        new CalibrationRunRepository.RunTargets(null, null, null),
        new CalibrationRunRepository.RunMetrics(null, null),
        new CalibrationRunRepository.RunAudit(null, Instant.now(), null, null, null, null))));
    when(runs.dimensionErrors(runId)).thenReturn(Map.of());
  }

  private static CalibrationAuditPort.AuditEvent promotionEvent(
      UUID runId, String action, String reason, Instant at) {
    return new CalibrationAuditPort.AuditEvent(UUID.randomUUID(),
        new CalibrationAuditPort.AuditMetadata(
            new CalibrationAuditPort.AuditScope(null, null, runId),
            new CalibrationAuditPort.AuditActor(UUID.randomUUID(), "SYSTEM"),
            new CalibrationAuditPort.AuditAction(action, reason),
            new CalibrationAuditPort.AuditCorrelation("req", null),
            new CalibrationAuditPort.AuditEvidence(
                new CalibrationAuditPort.AuditIntegrity(CalibrationAuditPort.MIN_EVENT_VERSION, null),
                Map.of(), at)));
  }

  // ---------------------------------------------------------------------------
  // ProviderCredentialController
  // ---------------------------------------------------------------------------

  @Test
  void rubricTemplateListAndGet() {
    var templates = mock(RubricTemplateService.class);
    var controller = new RubricTemplateController(templates, auth());
    when(templates.list()).thenReturn(List.of(version()));
    when(templates.get(any(UUID.class))).thenReturn(version());

    TemplatePage page = controller.list();
    RubricVersionResponse fetched = controller.get(UUID.randomUUID());

    assertThat(page.items()).hasSize(1);
    assertThat(fetched).isNotNull();
  }

  @Test
  void rubricTemplateCreateReturnsCreated() {
    var templates = mock(RubricTemplateService.class);
    var controller = new RubricTemplateController(templates, auth());
    when(templates.create(any(RubricInput.class), any(CallerIdentity.class))).thenReturn(version());

    var response = controller.create(new RubricInputRequest("Plantilla", List.of()));

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
  }

  @Test
  void rubricTemplateRetireReturnsNoContent() {
    var templates = mock(RubricTemplateService.class);
    var controller = new RubricTemplateController(templates, auth());
    UUID id = UUID.randomUUID();

    var response = controller.retire(id);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
    org.mockito.Mockito.verify(templates)
        .retire(org.mockito.ArgumentMatchers.eq(id), any(CallerIdentity.class));
  }

  @Test
  void rubricTemplateUpdateAndPublish() {
    var templates = mock(RubricTemplateService.class);
    var controller = new RubricTemplateController(templates, auth());
    when(templates.update(any(UUID.class), any(Long.class), any(RubricInput.class)))
        .thenReturn(version());

    RubricVersionResponse updated =
        controller.update(
            UUID.randomUUID(), 1L, new RubricInputRequest("Plantilla", List.of()));
    controller.publish(UUID.randomUUID());

    assertThat(updated).isNotNull();
  }

  @Test
  void rubricTemplateNextReturnsCreated() {
    var templates = mock(RubricTemplateService.class);
    var controller = new RubricTemplateController(templates, auth());
    when(templates.next(any(UUID.class), any(CallerIdentity.class))).thenReturn(version());

    var response = controller.next(UUID.randomUUID());

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
  }

  // ---------------------------------------------------------------------------
  // RubricController
  // ---------------------------------------------------------------------------

  @Test
  void rubricListAndGet() {
    var drafts = mock(RubricDraftService.class);
    var controller =
        rubricController(mock(RubricPublicationService.class), drafts, auth(), courseAuth());
    when(drafts.list(any(UUID.class))).thenReturn(List.of(version()));
    when(drafts.get(any(UUID.class), any(UUID.class))).thenReturn(version());

    RubricPage page = controller.list(UUID.randomUUID());
    RubricVersionResponse fetched = controller.get(UUID.randomUUID(), UUID.randomUUID());

    assertThat(page.items()).hasSize(1);
    assertThat(fetched).isNotNull();
  }

  @Test
  void rubricCreateFromTemplateReturnsCreated() {
    var drafts = mock(RubricDraftService.class);
    var controller =
        rubricController(mock(RubricPublicationService.class), drafts, auth(), courseAuth());
    when(drafts.createFromTemplate(
            any(UUID.class), any(UUID.class), any(String.class), any(CallerIdentity.class)))
        .thenReturn(version());

    var response =
        controller.create(
            UUID.randomUUID(),
            new CreateFromTemplateRequest(UUID.randomUUID(), "Rúbrica"));

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
  }

  @Test
  void rubricAutosaveReturnsTheSavedVersion() {
    var drafts = mock(RubricDraftService.class);
    var controller =
        rubricController(mock(RubricPublicationService.class), drafts, auth(), courseAuth());
    when(drafts.autosave(
            any(UUID.class),
            any(UUID.class),
            any(Long.class),
            any(RubricInput.class),
            any(CallerIdentity.class)))
        .thenReturn(version());

    RubricVersionResponse saved =
        controller.autosave(
            UUID.randomUUID(),
            UUID.randomUUID(),
            2L,
            new RubricInputRequest("Rúbrica", List.of()));

    assertThat(saved).isNotNull();
  }

  @Test
  void rubricCreateNextVersionAndPublish() {
    var drafts = mock(RubricDraftService.class);
    var publications = mock(RubricPublicationService.class);
    var controller = rubricController(publications, drafts, auth(), courseAuth());
    when(drafts.createNextVersion(any(UUID.class), any(UUID.class), any(CallerIdentity.class)))
        .thenReturn(version());

    var response = controller.createNextVersion(UUID.randomUUID(), UUID.randomUUID(), null);
    var published = controller.publish(UUID.randomUUID(), UUID.randomUUID());

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    assertThat(published.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
  }

  // ---------------------------------------------------------------------------
  // CalibrationActivationController
  // ---------------------------------------------------------------------------

  @Test
  void activationPreviewReturnsTokenAndLists() {
    var previews = mock(CalibrationActivationPreviewService.class);
    var confirmations = mock(CalibrationMigrationConfirmation.class);
    var controller =
        new CalibrationActivationController(
            previews,
            confirmations,
            mock(CalibrationActivationService.class),
            mock(CourseEvaluationStatusService.class),
            auth(),
            courseAuth());
    UUID migrable = UUID.randomUUID();
    UUID locked = UUID.randomUUID();
    when(previews.preview(any(UUID.class), any(UUID.class)))
        .thenReturn(new CalibrationMigrationPreview(List.of(migrable), List.of(locked)));
    when(confirmations.issue(any(UUID.class), any(UUID.class), any(Set.class)))
        .thenReturn("tok-abc");

    var preview = controller.preview(UUID.randomUUID(), UUID.randomUUID());

    assertThat(preview.previewToken()).isEqualTo("tok-abc");
    assertThat(preview.migrableChallengeIds()).containsExactly(migrable);
    assertThat(preview.lockedChallengeIds()).containsExactly(locked);
  }

  @Test
  void activationActivateReturnsTheActiveCalibration() {
    var activation = mock(CalibrationActivationService.class);
    var status = mock(CourseEvaluationStatusService.class);
    var controller =
        new CalibrationActivationController(
            mock(CalibrationActivationPreviewService.class),
            mock(CalibrationMigrationConfirmation.class),
            activation,
            status,
            auth(),
            courseAuth());
    UUID course = UUID.randomUUID();
    UUID runId = UUID.randomUUID();
    when(status.activeCalibration(any(UUID.class)))
        .thenReturn(Optional.of(new ActiveCalibration(course, runId, OffsetDateTime.now())));

    var response =
        controller.activate(
            course, runId, new ActivationInput("tok-abc", Set.of(UUID.randomUUID())));

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(response.getBody().calibrationRunId()).isEqualTo(runId);
  }

  @Test
  void activationActivateThrowsWhenTheCalibrationCannotBeRecovered() {
    var status = mock(CourseEvaluationStatusService.class);
    var controller =
        new CalibrationActivationController(
            mock(CalibrationActivationPreviewService.class),
            mock(CalibrationMigrationConfirmation.class),
            mock(CalibrationActivationService.class),
            status,
            auth(),
            courseAuth());
    when(status.activeCalibration(any(UUID.class))).thenReturn(Optional.empty());

    assertThatThrownBy(
            () ->
                controller.activate(
                    UUID.randomUUID(),
                    UUID.randomUUID(),
                    new ActivationInput("tok-abc", Set.of())))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("No se pudo recuperar la calibración activada");
  }

  // ---------------------------------------------------------------------------
  // RubricTemplateCatalogController
  // ---------------------------------------------------------------------------

  @Test
  void catalogListsOnlyPublishedTemplates() {
    var templates = mock(RubricTemplateService.class);
    var controller = new RubricTemplateCatalogController(templates, auth());
    when(templates.list())
        .thenReturn(
            List.of(
                new RubricVersion(
                    UUID.randomUUID(),
                    UUID.randomUUID(),
                    1,
                    "Plantilla A",
                    "PUBLISHED",
                    1L,
                    null,
                    List.of()),
                new RubricVersion(
                    UUID.randomUUID(),
                    UUID.randomUUID(),
                    1,
                    "Plantilla B",
                    "DRAFT",
                    1L,
                    null,
                    List.of())));

    var page = controller.list();

    assertThat(page.items()).hasSize(1);
    assertThat(page.items().get(0).name()).isEqualTo("Plantilla A");
  }

  // ---------------------------------------------------------------------------
  // CalibrationRunController
  // ---------------------------------------------------------------------------

  @Test
  void calibrationRunsListGroupsAndGet() {
    var service = mock(CalibrationRunService.class);
    var controller =
        new CalibrationRunController(
            service, auth(), courseAuth(), mock(ProviderCredentialRepository.class));
    when(service.list(any(UUID.class))).thenReturn(List.of(runView()));
    when(service.stabilityGroups(any(UUID.class)))
        .thenReturn(
            List.of(
                new CalibrationStabilityGroup(
                    UUID.randomUUID(),
                    "STABLE",
                    BigDecimal.ONE,
                    Instant.now(),
                    Instant.now(),
                    List.of(runView()))));
    when(service.get(any(UUID.class), any(UUID.class))).thenReturn(runView());

    var page = controller.list(UUID.randomUUID());
    var groups = controller.groups(UUID.randomUUID());
    var fetched = controller.get(UUID.randomUUID(), UUID.randomUUID());

    assertThat(page.items()).hasSize(1);
    assertThat(groups.items()).hasSize(1);
    assertThat(fetched).isNotNull();
  }

  @Test
  void calibrationRunCreateReturnsAccepted() {
    var service = mock(CalibrationRunService.class);
    var deployments = mock(ProviderCredentialRepository.class);
    var controller = new CalibrationRunController(service, auth(), courseAuth(), deployments);
    when(deployments.calibrationTarget()).thenReturn(Optional.of(deployment()));
    when(service.enqueue(any(CalibrationRunService.EnqueueRequest.class)))
        .thenReturn(runView());

    var response =
        controller.create(
            UUID.randomUUID(),
            new Request(UUID.randomUUID(), UUID.randomUUID()),
            UUID.randomUUID());

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
  }

  @Test
  void calibrationRunCreateThrowsWithoutCandidateModel() {
    var deployments = mock(ProviderCredentialRepository.class);
    var controller =
        new CalibrationRunController(
            mock(CalibrationRunService.class), auth(), courseAuth(), deployments);
    when(deployments.calibrationTarget()).thenReturn(Optional.empty());

    assertThatThrownBy(
            () ->
                controller.create(
                    UUID.randomUUID(),
                    new Request(UUID.randomUUID(), UUID.randomUUID()),
                    UUID.randomUUID()))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("El administrador debe seleccionar un modelo candidato");
  }

  // ---------------------------------------------------------------------------
  // helpers
  // ---------------------------------------------------------------------------

  private static GoldenSetAuthorization auth() {
    var auth = mock(GoldenSetAuthorization.class);
    when(auth.requirePermittedUser()).thenReturn(actor());
    when(auth.requirePermittedUser()).thenReturn(actor());
    when(auth.requirePermittedUserOrTemplateManager()).thenReturn(actor());
    when(auth.requirePermittedUserOrInstitutionalManager()).thenReturn(actor());
    when(auth.requirePermittedUserOrService()).thenReturn(actor());
    when(auth.requirePermittedUserOrService()).thenReturn(actor());
    when(auth.requireInstitutionalReader()).thenReturn(actor());
    when(auth.requireInstitutionalWriter()).thenReturn(actor());
    return auth;
  }

  private static CourseAuthorization courseAuth() {
    return mock(CourseAuthorization.class);
  }

  private static Deployment deployment() {
    return new Deployment(
        new DeploymentIdentity(UUID.randomUUID(), UUID.randomUUID(), "openai-compatible", "credencial", "gpt-4o-mini"),
        new DeploymentStatus("ACTIVE", Instant.now(), 0, Instant.now(), Map.of()));
  }

  private static GoldenSetCaseInputRequest caseInput() throws Exception {
    return new GoldenSetCaseInputRequest(
        new com.fasterxml.jackson.databind.ObjectMapper().readTree("{\"role\":\"TUTOR\"}"),
        null,
        null,
        "alumno",
        com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode(),
        null);
  }

  private static Dimension anyDimension() {
    return Dimension.AUTONOMY;
  }

  private static CourseGoldenSetController goldenSetController(
      CourseGoldenSetService service, GoldenSetAuthorization identity, CourseAuthorization courses) {
    return new CourseGoldenSetController(service, identity, courses,
        creation(mock(VerificationIdempotencyPort.class)));
  }

  private static RubricController rubricController(
      RubricPublicationService publications, RubricDraftService drafts,
      GoldenSetAuthorization identity, CourseAuthorization courses) {
    return new RubricController(publications, drafts, identity, courses,
        creation(mock(VerificationIdempotencyPort.class)));
  }
}
