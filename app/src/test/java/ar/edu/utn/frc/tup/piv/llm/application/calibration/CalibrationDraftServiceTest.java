package ar.edu.utn.frc.tup.piv.llm.application.calibration;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.CourseMembershipFixtures;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillAuthorizationPort;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationDraftRun;
import ar.edu.utn.frc.tup.piv.llm.application.port.in.SkillManagementUseCase;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationAuditPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftPort.ResourceSelection;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftRunPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationLaunchPort;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft.DraftIdentity;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft.DraftProgress;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft.DraftScope;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft.DraftTimestamps;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft.TargetType;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraftState;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import org.springframework.http.HttpStatus;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class CalibrationDraftServiceTest {

  private CalibrationResourceAuthorization authorization;
  private CalibrationDraftPort drafts;
  private CalibrationAuditPort audit;
  private SkillManagementUseCase skills;
  private CalibrationBudgetService budget;
  private CalibrationDraftRunPort runDispatcher;
  private CalibrationLaunchPort launches;

  private CalibrationDraftService service;
  private ar.edu.utn.frc.tup.piv.llm.application.skill.CalibrationSkillProfileSnapshotService
      skillProfileSnapshots;
  private final UUID profileSnapshotId = UUID.randomUUID();

  private final UUID courseId = UUID.randomUUID();
  private final UUID ownerId = UUID.randomUUID();
  private final UUID draftId = UUID.randomUUID();
  private final UUID challengeId = UUID.randomUUID();
  private final CallerIdentity actor = new CallerIdentity("gateway", ownerId, "req-1", "trace-1");

  @Test
  void startRun_usesTheCandidateSelectedByTheAdministrator() {
    CalibrationDraft current = createDraft(CalibrationDraftState.DRAFT, 1, "{}");
    when(authorization.requireDraftMutation(courseId, draftId, actor)).thenReturn(current);
    UUID rubric = UUID.randomUUID();
    UUID golden = UUID.randomUUID();
    UUID candidate = UUID.randomUUID();
    when(drafts.findResourceSelection(draftId))
        .thenReturn(Optional.of(new ResourceSelection(rubric, golden, null, List.of())));
    when(runDispatcher.calibrationTarget())
        .thenReturn(Optional.of(new CalibrationDraftRunPort.DeploymentTarget(candidate)));
    when(runDispatcher.countCases(golden)).thenReturn(5);
    when(runDispatcher.find(courseId, draftId)).thenReturn(Optional.empty());
    when(runDispatcher.create(eq(courseId), eq(draftId), any(), any(), eq(ownerId)))
        .thenReturn(new CalibrationDraftRun(UUID.randomUUID(), courseId, "COURSE", "QUEUED", 0,
            rubric, golden, candidate, null, null, "DRAFT", Instant.now(), null, null, null, null));
    when(drafts.consume(draftId, 1))
        .thenReturn(createDraft(CalibrationDraftState.CONSUMED, 2, "{}"));

    service.startRun(courseId, draftId, UUID.randomUUID(), actor);

    var target = org.mockito.ArgumentCaptor.forClass(CalibrationDraftRunPort.RunTarget.class);
    verify(runDispatcher).create(eq(courseId), eq(draftId), target.capture(), any(), eq(ownerId));
    assertThat(target.getValue().deploymentId()).isEqualTo(candidate);
    verify(budget).requireProviderCapabilities(draftId, candidate);
    verify(runDispatcher, org.mockito.Mockito.never()).courseEvaluator(any());
  }

  @Test
  void startRun_usesCourseEvaluatorWhenThereIsNoGlobalCandidate() {
    CalibrationDraft current = createDraft(CalibrationDraftState.DRAFT, 1, "{}");
    when(authorization.requireDraftMutation(courseId, draftId, actor)).thenReturn(current);
    UUID rubricVer = UUID.randomUUID();
    UUID goldenVer = UUID.randomUUID();
    when(drafts.findResourceSelection(draftId))
        .thenReturn(Optional.of(new ResourceSelection(rubricVer, goldenVer, null, List.of())));
    UUID courseModel = UUID.randomUUID();
    when(runDispatcher.courseEvaluator(courseId))
        .thenReturn(Optional.of(new CalibrationDraftRunPort.DeploymentTarget(courseModel)));
    when(runDispatcher.countCases(goldenVer)).thenReturn(5);
    when(runDispatcher.find(courseId, draftId)).thenReturn(Optional.empty());
    UUID runId = UUID.randomUUID();
    when(runDispatcher.create(eq(courseId), eq(draftId), any(), any(), eq(ownerId)))
        .thenReturn(new CalibrationDraftRun(runId, courseId, "COURSE", "QUEUED", 0,
            rubricVer, goldenVer, courseModel, null, null, "DRAFT", Instant.now(), null, null, null,
            null));
    when(drafts.consume(draftId, 1))
        .thenReturn(createDraft(CalibrationDraftState.CONSUMED, 2, "{}"));

    service.startRun(courseId, draftId, UUID.randomUUID(), actor);

    var target = org.mockito.ArgumentCaptor.forClass(CalibrationDraftRunPort.RunTarget.class);
    verify(runDispatcher).create(eq(courseId), eq(draftId), target.capture(), any(), eq(ownerId));
    assertThat(target.getValue().deploymentId()).isEqualTo(courseModel);
    verify(budget).requireProviderCapabilities(draftId, courseModel);
    verify(runDispatcher).calibrationTarget();
    verify(runDispatcher, org.mockito.Mockito.never()).registerChallengeRun(any(), any(), any(), any(), any());
  }

  @Test
  void startRun_challengeDraft_tiesTheRunToItsChallenge() {
    Instant now = Instant.now();
    CalibrationDraft current = new CalibrationDraft(
        new DraftIdentity(draftId, new DraftScope(courseId, challengeId), TargetType.CHALLENGE, ownerId),
        new DraftProgress(1, CalibrationDraftState.DRAFT, "{}"), new DraftTimestamps(now, now, null));
    when(authorization.requireDraftMutation(courseId, draftId, actor)).thenReturn(current);
    UUID rubricVer = UUID.randomUUID();
    UUID goldenVer = UUID.randomUUID();
    when(drafts.findResourceSelection(draftId))
        .thenReturn(Optional.of(new ResourceSelection(rubricVer, goldenVer, challengeId, List.of())));
    UUID courseModel = UUID.randomUUID();
    when(runDispatcher.courseEvaluator(courseId))
        .thenReturn(Optional.of(new CalibrationDraftRunPort.DeploymentTarget(courseModel)));
    when(runDispatcher.countCases(goldenVer)).thenReturn(5);
    when(runDispatcher.find(courseId, draftId)).thenReturn(Optional.empty());
    UUID runId = UUID.randomUUID();
    when(runDispatcher.create(eq(courseId), eq(draftId), any(), any(), eq(ownerId)))
        .thenReturn(new CalibrationDraftRun(runId, courseId, "COURSE", "QUEUED", 0,
            rubricVer, goldenVer, courseModel, null, null, "DRAFT", Instant.now(), null, null, null,
            null));
    when(drafts.consume(draftId, 1))
        .thenReturn(createDraft(CalibrationDraftState.CONSUMED, 2, "{}"));

    service.startRun(courseId, draftId, UUID.randomUUID(), actor);

    verify(runDispatcher).registerChallengeRun(runId, courseId, challengeId, draftId, ownerId);
  }

  @Test
  void startRun_publishesTheDraftVersionsBeforeQueueingTheRun() {
    CalibrationDraft current = createDraft(CalibrationDraftState.DRAFT, 1, "{}");
    when(authorization.requireDraftMutation(courseId, draftId, actor)).thenReturn(current);
    UUID rubricVer = UUID.randomUUID();
    UUID goldenVer = UUID.randomUUID();
    when(drafts.findResourceSelection(draftId))
        .thenReturn(Optional.of(new ResourceSelection(rubricVer, goldenVer, null, List.of())));
    UUID courseModel = UUID.randomUUID();
    when(runDispatcher.courseEvaluator(courseId))
        .thenReturn(Optional.of(new CalibrationDraftRunPort.DeploymentTarget(courseModel)));
    when(runDispatcher.countCases(goldenVer)).thenReturn(5);
    when(runDispatcher.find(courseId, draftId)).thenReturn(Optional.empty());
    when(runDispatcher.create(eq(courseId), eq(draftId), any(), any(), eq(ownerId)))
        .thenReturn(new CalibrationDraftRun(UUID.randomUUID(), courseId, "COURSE", "QUEUED", 0,
            rubricVer, goldenVer, courseModel, null, null, "DRAFT", Instant.now(), null, null, null, null));
    when(drafts.consume(draftId, 1)).thenReturn(createDraft(CalibrationDraftState.CONSUMED, 2, "{}"));

    service.startRun(courseId, draftId, UUID.randomUUID(), actor);

    var order = org.mockito.Mockito.inOrder(launches, runDispatcher);
    order.verify(launches).publishDraftVersions(courseId, rubricVer, goldenVer, actor);
    order.verify(runDispatcher).create(eq(courseId), eq(draftId), any(), any(), eq(ownerId));
  }

  @Test
  void startRun_aRunAlreadyQueuedForTheDraftIsReturnedWithoutPublishingAgain() {
    CalibrationDraft current = createDraft(CalibrationDraftState.DRAFT, 1, "{}");
    when(authorization.requireDraftMutation(courseId, draftId, actor)).thenReturn(current);
    UUID rubricVer = UUID.randomUUID();
    UUID goldenVer = UUID.randomUUID();
    when(drafts.findResourceSelection(draftId))
        .thenReturn(Optional.of(new ResourceSelection(rubricVer, goldenVer, null, List.of())));
    UUID courseModel = UUID.randomUUID();
    when(runDispatcher.courseEvaluator(courseId))
        .thenReturn(Optional.of(new CalibrationDraftRunPort.DeploymentTarget(courseModel)));
    when(runDispatcher.countCases(goldenVer)).thenReturn(5);
    var queued = new CalibrationDraftRun(UUID.randomUUID(), courseId, "COURSE", "QUEUED", 0,
        rubricVer, goldenVer, courseModel, null, null, "DRAFT", Instant.now(), null, null, null, null);
    when(runDispatcher.find(courseId, draftId)).thenReturn(Optional.of(queued));

    assertThat(service.startRun(courseId, draftId, UUID.randomUUID(), actor)).isEqualTo(queued);
    verifyNoInteractions(launches);
  }

  @Test
  void startRun_existingDraftRejectsAnotherSelectedModel() {
    CalibrationDraft current = createDraft(CalibrationDraftState.CONSUMED, 1, "{}");
    when(authorization.requireDraftMutation(courseId, draftId, actor)).thenReturn(current);
    UUID model = UUID.randomUUID();
    var queued = new CalibrationDraftRun(UUID.randomUUID(), courseId, "COURSE", "QUEUED", 0,
        UUID.randomUUID(), UUID.randomUUID(), model, null, null, "DRAFT", Instant.now(), null, null, null, null);
    when(runDispatcher.find(courseId, draftId)).thenReturn(Optional.of(queued));

    assertThat(service.startRun(courseId, draftId, UUID.randomUUID(), actor, model)).isEqualTo(queued);
    assertThat(service.startRun(courseId, draftId, UUID.randomUUID(), actor, null)).isEqualTo(queued);
    assertThatThrownBy(() -> service.startRun(courseId, draftId, UUID.randomUUID(), actor, UUID.randomUUID()))
        .isInstanceOfSatisfying(CodedException.class, error -> {
          assertThat(error.code()).isEqualTo("CALIBRATION_DRAFT_RUN_MODEL_MISMATCH");
          assertThat(error.getMessage()).isEqualTo("Este borrador ya tiene una corrida con otro modelo");
          assertThat(LlmErrorCode.statusOf(error)).isEqualTo(HttpStatus.CONFLICT);
        });
  }

  @Test
  void startRun_pickedCandidate_winsOverTheCourseEvaluatorAndTheGlobalTarget() {
    CalibrationDraft current = createDraft(CalibrationDraftState.DRAFT, 1, "{}");
    when(authorization.requireDraftMutation(courseId, draftId, actor)).thenReturn(current);
    UUID rubricVer = UUID.randomUUID();
    UUID goldenVer = UUID.randomUUID();
    when(drafts.findResourceSelection(draftId))
        .thenReturn(Optional.of(new ResourceSelection(rubricVer, goldenVer, null, List.of())));
    UUID picked = UUID.randomUUID();
    when(runDispatcher.candidates()).thenReturn(List.of(
        new CalibrationDraftRunPort.Candidate(UUID.randomUUID(), "groq", "k1", "m1", 1),
        new CalibrationDraftRunPort.Candidate(picked, "groq", "k2", "m2", 2)));
    when(runDispatcher.countCases(goldenVer)).thenReturn(5);
    when(runDispatcher.find(courseId, draftId)).thenReturn(Optional.empty());
    when(runDispatcher.create(eq(courseId), eq(draftId), any(), any(), eq(ownerId)))
        .thenReturn(new CalibrationDraftRun(UUID.randomUUID(), courseId, "COURSE", "QUEUED", 0,
            rubricVer, goldenVer, picked, null, null, "DRAFT", Instant.now(), null, null, null, null));
    when(drafts.consume(draftId, 1)).thenReturn(createDraft(CalibrationDraftState.CONSUMED, 2, "{}"));

    service.startRun(courseId, draftId, UUID.randomUUID(), actor, picked);

    var target = org.mockito.ArgumentCaptor.forClass(CalibrationDraftRunPort.RunTarget.class);
    verify(runDispatcher).create(eq(courseId), eq(draftId), target.capture(), any(), eq(ownerId));
    assertThat(target.getValue().deploymentId()).isEqualTo(picked);
    verify(budget).requireProviderCapabilities(draftId, picked);
  }

@Test
  void startRun_pickedModelAssignedToTheCourseThatIsNotACandidate_isAccepted() {
    CalibrationDraft current = createDraft(CalibrationDraftState.DRAFT, 1, "{}");
    when(authorization.requireDraftMutation(courseId, draftId, actor)).thenReturn(current);
    UUID rubricVer = UUID.randomUUID();
    UUID goldenVer = UUID.randomUUID();
    when(drafts.findResourceSelection(draftId))
        .thenReturn(Optional.of(new ResourceSelection(rubricVer, goldenVer, null, List.of())));
    UUID own = UUID.randomUUID();
    when(runDispatcher.candidates()).thenReturn(List.of());
    when(runDispatcher.courseEvaluator(courseId)).thenReturn(Optional.of(new CalibrationDraftRunPort.DeploymentTarget(own)));
    when(runDispatcher.deployment(own))
        .thenReturn(Optional.of(new CalibrationDraftRunPort.Candidate(own, "openai", "k", "m", null)));
    when(runDispatcher.countCases(goldenVer)).thenReturn(5);
    when(runDispatcher.find(courseId, draftId)).thenReturn(Optional.empty());
    when(runDispatcher.create(eq(courseId), eq(draftId), any(), any(), eq(ownerId)))
        .thenReturn(new CalibrationDraftRun(UUID.randomUUID(), courseId, "COURSE", "QUEUED", 0,
            rubricVer, goldenVer, own, null, null, "DRAFT", Instant.now(), null, null, null, null));
    when(drafts.consume(draftId, 1)).thenReturn(createDraft(CalibrationDraftState.CONSUMED, 2, "{}"));

    service.startRun(courseId, draftId, UUID.randomUUID(), actor, own);

    var target = org.mockito.ArgumentCaptor.forClass(CalibrationDraftRunPort.RunTarget.class);
    verify(runDispatcher).create(eq(courseId), eq(draftId), target.capture(), any(), eq(ownerId));
    assertThat(target.getValue().deploymentId()).isEqualTo(own);
  }

  @Test
  void startRun_pickedModelThatIsNotACandidate_is422AndCreatesNothing() {
    CalibrationDraft current = createDraft(CalibrationDraftState.DRAFT, 1, "{}");
    when(authorization.requireDraftMutation(courseId, draftId, actor)).thenReturn(current);
    when(drafts.findResourceSelection(draftId)).thenReturn(Optional.of(
        new ResourceSelection(UUID.randomUUID(), UUID.randomUUID(), null, List.of())));
    when(runDispatcher.candidates()).thenReturn(List.of(
        new CalibrationDraftRunPort.Candidate(UUID.randomUUID(), "groq", "k1", "m1", 1)));

    assertThatThrownBy(() -> service.startRun(courseId, draftId, UUID.randomUUID(), actor, UUID.randomUUID()))
        .isInstanceOfSatisfying(CodedException.class, coded -> assertThat(coded.errors()).hasSize(1));

    verify(runDispatcher, never()).create(any(), any(), any(), any(), any());
    verify(drafts, never()).consume(any(), anyLong());
  }

  @Test
  void startRun_snapshotsTheQueuedRun() {
    CalibrationDraft current = createDraft(CalibrationDraftState.DRAFT, 1, "{}");
    when(authorization.requireDraftMutation(courseId, draftId, actor)).thenReturn(current);
    UUID rubricVer = UUID.randomUUID();
    UUID goldenVer = UUID.randomUUID();
    when(drafts.findResourceSelection(draftId))
        .thenReturn(Optional.of(new ResourceSelection(rubricVer, goldenVer, null, List.of())));
    UUID model = UUID.randomUUID();
    when(runDispatcher.courseEvaluator(courseId))
        .thenReturn(Optional.of(new CalibrationDraftRunPort.DeploymentTarget(model)));
    when(runDispatcher.countCases(goldenVer)).thenReturn(3);
    when(runDispatcher.find(courseId, draftId)).thenReturn(Optional.empty());
    UUID runId = UUID.randomUUID();
    when(runDispatcher.create(eq(courseId), eq(draftId), any(), any(), eq(ownerId)))
        .thenReturn(new CalibrationDraftRun(runId, courseId, "COURSE", "QUEUED", 0,
            rubricVer, goldenVer, model, null, null, "DRAFT", Instant.now(), null, null, null, null));
    UUID profile = UUID.randomUUID();
    when(skillProfileSnapshots.capture(any())).thenReturn(profile);
    when(drafts.consume(draftId, 1))
        .thenReturn(createDraft(CalibrationDraftState.CONSUMED, 2, "{}"));

    var run = service.startRun(courseId, draftId, UUID.randomUUID(), actor);

    assertThat(run.id()).isEqualTo(runId);
    verify(runDispatcher).bindEffectiveProfile(runId, profile);
    verify(runDispatcher).snapshot(runId);
    verify(runDispatcher).recordQueued(runId, courseId, draftId, actor);
  }

  @Test
  void startRun_freezesTheTeacherRulesInTheSameTransactionThatStartsTheRun() {
    var rules = mock(ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluatorRulesPort.class);
    var organizations = new ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext();
    UUID organization = UUID.randomUUID();
    service.setTeacherRules(rules, organizations);
    CalibrationDraft current = createDraft(CalibrationDraftState.DRAFT, 1, "{}");
    when(authorization.requireDraftMutation(courseId, draftId, actor)).thenReturn(current);
    UUID rubricVer = UUID.randomUUID();
    UUID goldenVer = UUID.randomUUID();
    when(drafts.findResourceSelection(draftId))
        .thenReturn(Optional.of(new ResourceSelection(rubricVer, goldenVer, null, List.of())));
    UUID model = UUID.randomUUID();
    when(runDispatcher.courseEvaluator(courseId))
        .thenReturn(Optional.of(new CalibrationDraftRunPort.DeploymentTarget(model)));
    when(runDispatcher.countCases(goldenVer)).thenReturn(3);
    when(runDispatcher.find(courseId, draftId)).thenReturn(Optional.empty());
    UUID runId = UUID.randomUUID();
    when(runDispatcher.create(eq(courseId), eq(draftId), any(), any(), eq(ownerId)))
        .thenReturn(new CalibrationDraftRun(runId, courseId, "COURSE", "QUEUED", 0,
            rubricVer, goldenVer, model, null, null, "DRAFT", Instant.now(), null, null, null, null));
    when(drafts.consume(draftId, 1)).thenReturn(createDraft(CalibrationDraftState.CONSUMED, 2, "{}"));

    try (var binding = organizations.bindOrganization(organization)) {
      service.startRun(courseId, draftId, UUID.randomUUID(), actor);
    }

    verify(rules).snapshotForRun(organization, courseId, runId);
  }

  @BeforeEach
  void setUp() {
    authorization = mock(CalibrationResourceAuthorization.class);
    drafts = mock(CalibrationDraftPort.class);
    audit = mock(CalibrationAuditPort.class);
    skills = mock(SkillManagementUseCase.class);
    budget = mock(CalibrationBudgetService.class);
    skillProfileSnapshots = mock(
        ar.edu.utn.frc.tup.piv.llm.application.skill.CalibrationSkillProfileSnapshotService.class);
    when(skillProfileSnapshots.capture(any())).thenReturn(profileSnapshotId);

    runDispatcher = mock(CalibrationDraftRunPort.class);

    launches = mock(CalibrationLaunchPort.class);
    service = new CalibrationDraftService(
        authorization, drafts, audit, skills, budget, runDispatcher,
        new CalibrationLaunchSupport(skillProfileSnapshots, launches));
  }

  private CalibrationDraft createDraft(CalibrationDraftState state, long revision, String baseline) {
    Instant now = Instant.now();
    return new CalibrationDraft(
        new DraftIdentity(draftId, new DraftScope(courseId, null), TargetType.COURSE, ownerId),
        new DraftProgress(revision, state, baseline),
        new DraftTimestamps(now, now, state == CalibrationDraftState.CONSUMED ? now : null));
  }

  @Test
  void create_courseTarget_success() {
    when(drafts.create(any(), any())).thenAnswer(inv -> inv.getArgument(0));

    CalibrationDraft created = service.create(courseId, null, "{\"key\":\"val\"}", null, actor);

    assertThat(created.courseId()).isEqualTo(courseId);
    assertThat(created.targetType()).isEqualTo(TargetType.COURSE);
    assertThat(created.revision()).isEqualTo(0);
    verify(authorization).requireCourseMutation(courseId, actor);
    verify(drafts).create(any(), any());
    verify(audit).append(any());
  }

  @Test
  void create_challengeTarget_setsChallengeScope() {
    when(drafts.create(any(), any())).thenAnswer(inv -> inv.getArgument(0));

    CalibrationDraft created = service.create(courseId, challengeId, "{}", null, actor);

    assertThat(created.challengeId()).isEqualTo(challengeId);
    assertThat(created.targetType()).isEqualTo(TargetType.CHALLENGE);
  }

  @Test
  void create_invalidBaseline_throwsIllegalArgument() {
    assertThatThrownBy(() -> service.create(courseId, null, "not-json", null, actor))
        .satisfies(error -> assertBaselineRejected(error));
    assertThatThrownBy(() -> service.create(courseId, null, null, null, actor))
        .satisfies(error -> assertBaselineRejected(error));
    assertThatThrownBy(() -> service.create(courseId, null, "[]", null, actor))
        .satisfies(error -> assertBaselineRejected(error));
  }

  @Test
  void create_selectionOfAnotherChallenge_isRejectedAsInvalidSelection() {
    ResourceSelection foreign = new ResourceSelection(null, null, UUID.randomUUID(), List.of());

    assertThatThrownBy(() -> service.create(courseId, UUID.randomUUID(), "{}", foreign, actor))
        .satisfies(error -> {
          assertCoded(error, "VALIDATION_ERROR", HttpStatus.UNPROCESSABLE_ENTITY,
              "Draft challenge selection does not match its scope");
          assertFieldError(error, "selection", "VALIDATION_INVALID_VALUE");
        });
  }

  private static void assertBaselineRejected(Throwable error) {
    assertCoded(error, "VALIDATION_ERROR", HttpStatus.UNPROCESSABLE_ENTITY,
        "Calibration draft baseline must be a JSON object");
    assertFieldError(error, "baseline", "VALIDATION_INVALID_FORMAT");
  }

  private static void assertCoded(Throwable error, String code, HttpStatus status, String detail) {
    assertThat(error).isInstanceOfSatisfying(CodedException.class, coded -> {
      assertThat(coded.code()).isEqualTo(code);
      assertThat(LlmErrorCode.statusOf(coded)).isEqualTo(status);
      assertThat(coded.getMessage()).isEqualTo(detail);
    });
  }

  private static void assertFieldError(Throwable error, String field, String fieldCode) {
    assertThat(((CodedException) error).errors())
        .hasSize(1)
        .first()
        .satisfies(entry -> assertThat(entry)
            .containsEntry("field", field).containsEntry("code", fieldCode));
  }

  @Test
  void get_byCourseAndDraftId_auditsAndReturns() {
    CalibrationDraft draft = createDraft(CalibrationDraftState.DRAFT, 1, "{}");
    when(authorization.requireDraftOwner(courseId, draftId, actor)).thenReturn(draft);

    CalibrationDraft result = service.get(courseId, draftId, actor);

    assertThat(result).isSameAs(draft);
    verify(audit).append(any());
  }

  @Test
  void get_byDraftId_auditsAndReturns() {
    CalibrationDraft draft = createDraft(CalibrationDraftState.DRAFT, 1, "{}");
    when(authorization.requireDraftOwner(draftId, actor)).thenReturn(draft);

    CalibrationDraft result = service.get(draftId, actor);

    assertThat(result).isSameAs(draft);
    verify(audit).append(any());
  }

  @Test
  void getResourceSelection_success() {
    CalibrationDraft draft = createDraft(CalibrationDraftState.DRAFT, 1, "{}");
    when(authorization.requireDraftOwner(draftId, actor)).thenReturn(draft);

    ResourceSelection selection = new ResourceSelection(UUID.randomUUID(), UUID.randomUUID(), challengeId, List.of());
    when(drafts.findResourceSelection(draftId)).thenReturn(Optional.of(selection));

    ResourceSelection result = service.getResourceSelection(draftId, actor);

    assertThat(result).isSameAs(selection);
    verify(audit).append(any());
  }

  @Test
  void update_success() {
    CalibrationDraft current = createDraft(CalibrationDraftState.DRAFT, 0, "{}");
    when(authorization.requireDraftMutation(draftId, actor)).thenReturn(current);

    CalibrationDraft updated = createDraft(CalibrationDraftState.DRAFT, 1, "{\"k\":\"v\"}");
    when(drafts.update(eq(draftId), eq(0L), eq("{\"k\":\"v\"}"), any())).thenReturn(updated);

    CalibrationDraft result = service.update(draftId, 0, "{\"k\":\"v\"}", null, actor);

    assertThat(result).isSameAs(updated);
    verify(audit).append(any());
  }

  @Test
  void update_whenConsumed_throwsIllegalState() {
    CalibrationDraft consumed = createDraft(CalibrationDraftState.CONSUMED, 1, "{}");
    when(authorization.requireDraftMutation(draftId, actor)).thenReturn(consumed);

    assertThatThrownBy(() -> service.update(draftId, 1, "{}", null, actor))
        .satisfies(error -> assertCoded(error, "LLM_CALIBRATION_DRAFT_NOT_EDITABLE",
            HttpStatus.CONFLICT, "Calibration draft is no longer editable"));
  }

  @Test
  void uploadSkill_success() {
    CalibrationDraft current = createDraft(CalibrationDraftState.DRAFT, 2, "{}");
    when(authorization.requireDraftMutation(courseId, draftId, actor)).thenReturn(current);

    ResourceSelection sel = new ResourceSelection(null, null, null, List.of());
    when(drafts.findResourceSelection(draftId)).thenReturn(Optional.of(sel));

    UUID skillVersionId = UUID.randomUUID();
    when(skills.create(any())).thenReturn(new SkillManagementUseCase.Result(
        skillVersionId, UUID.randomUUID(), "k", "name", "desc", 1, "# text", "hash",
        ar.edu.utn.frc.tup.piv.llm.domain.skill.SkillState.AVAILABLE, courseId, false));

    CalibrationDraft updatedDraft = createDraft(CalibrationDraftState.DRAFT, 3, "{}");
    when(drafts.update(eq(draftId), eq(2L), any(), any())).thenReturn(updatedDraft);

    CalibrationDraftService.DraftSkillUploadCommand cmd = new CalibrationDraftService.DraftSkillUploadCommand(
        courseId, draftId, 2, "k", "name", "desc", "# text", actor);

    var res = service.uploadSkill(cmd);

    assertThat(res.skillVersionId()).isEqualTo(skillVersionId);
    assertThat(res.revision()).isEqualTo(3);
    verify(budget).validateSkillUpload(eq(courseId), eq("# text"), any());
  }

  @Test
  void uploadSkill_revisionConflict_throwsIllegalState() {
    CalibrationDraft current = createDraft(CalibrationDraftState.DRAFT, 5, "{}");
    when(authorization.requireDraftMutation(courseId, draftId, actor)).thenReturn(current);

    CalibrationDraftService.DraftSkillUploadCommand cmd = new CalibrationDraftService.DraftSkillUploadCommand(
        courseId, draftId, 2, "k", "name", "desc", "# text", actor);

    assertThatThrownBy(() -> service.uploadSkill(cmd))
        .satisfies(error -> assertCoded(error, "CALIBRATION_DRAFT_REVISION_CONFLICT",
            HttpStatus.CONFLICT, "Calibration draft revision conflict"));
  }

  @Test
  void consume_success() {
    CalibrationDraft current = createDraft(CalibrationDraftState.DRAFT, 1, "{}");
    when(authorization.requireDraftMutation(draftId, actor)).thenReturn(current);

    CalibrationDraft consumed = createDraft(CalibrationDraftState.CONSUMED, 2, "{}");
    when(drafts.consume(draftId, 1)).thenReturn(consumed);

    CalibrationDraft result = service.consume(draftId, 1, actor);

    assertThat(result.state()).isEqualTo(CalibrationDraftState.CONSUMED);
  }

  @Test
  void abandon_success() {
    CalibrationDraft current = createDraft(CalibrationDraftState.DRAFT, 1, "{}");
    when(authorization.requireDraftMutation(draftId, actor)).thenReturn(current);

    CalibrationDraft abandoned = createDraft(CalibrationDraftState.ABANDONED, 2, "{}");
    when(drafts.abandon(draftId, 1)).thenReturn(abandoned);

    CalibrationDraft result = service.abandon(draftId, 1, "REASON", actor);

    assertThat(result.state()).isEqualTo(CalibrationDraftState.ABANDONED);
  }

  @Test
  void startRun_incompleteDraft_throwsIllegalArgument() {
    CalibrationDraft current = createDraft(CalibrationDraftState.DRAFT, 1, "{}");
    when(authorization.requireDraftMutation(courseId, draftId, actor)).thenReturn(current);
    when(drafts.findResourceSelection(draftId)).thenReturn(Optional.of(new ResourceSelection(null, null, null, List.of())));

    assertThatThrownBy(() -> service.startRun(courseId, draftId, UUID.randomUUID(), actor))
        .satisfies(error -> assertCoded(error, "LLM_CALIBRATION_DRAFT_INCOMPLETE",
            HttpStatus.UNPROCESSABLE_ENTITY, "DRAFT_INCOMPLETE"));
  }

  @Test
  void startRun_withoutStoredSelection_isIncomplete() {
    CalibrationDraft current = createDraft(CalibrationDraftState.DRAFT, 1, "{}");
    when(authorization.requireDraftMutation(courseId, draftId, actor)).thenReturn(current);
    when(drafts.findResourceSelection(draftId)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.startRun(courseId, draftId, UUID.randomUUID(), actor))
        .satisfies(error -> assertCoded(error, "LLM_CALIBRATION_DRAFT_INCOMPLETE",
            HttpStatus.UNPROCESSABLE_ENTITY, "DRAFT_INCOMPLETE"));
  }

  @Test
  void startRun_withoutIdempotencyKey_isRejectedAsMissingField() {
    CalibrationDraft current = createDraft(CalibrationDraftState.DRAFT, 1, "{}");
    when(authorization.requireDraftMutation(courseId, draftId, actor)).thenReturn(current);
    UUID goldenVer = UUID.randomUUID();
    when(drafts.findResourceSelection(draftId)).thenReturn(Optional.of(
        new ResourceSelection(UUID.randomUUID(), goldenVer, null, List.of())));
    when(runDispatcher.calibrationTarget()).thenReturn(Optional.of(
        new CalibrationDraftRunPort.DeploymentTarget(UUID.randomUUID())));
    when(runDispatcher.countCases(goldenVer)).thenReturn(5);

    assertThatThrownBy(() -> service.startRun(courseId, draftId, null, actor))
        .satisfies(error -> {
          assertCoded(error, "VALIDATION_ERROR", HttpStatus.UNPROCESSABLE_ENTITY,
              "IDEMPOTENCY_KEY_REQUIRED");
          assertFieldError(error, "idempotencyKey", "VALIDATION_REQUIRED");
        });
  }

  @Test
  void startRun_goldenSetTooFewCases_throwsIncompleteGoldenSetException() {
    CalibrationDraft current = createDraft(CalibrationDraftState.DRAFT, 1, "{}");
    when(authorization.requireDraftMutation(courseId, draftId, actor)).thenReturn(current);

    UUID rubricVer = UUID.randomUUID();
    UUID goldenVer = UUID.randomUUID();
    when(drafts.findResourceSelection(draftId)).thenReturn(Optional.of(new ResourceSelection(rubricVer, goldenVer, null, List.of())));

    UUID depId = UUID.randomUUID();
    when(runDispatcher.calibrationTarget()).thenReturn(Optional.of(
        new CalibrationDraftRunPort.DeploymentTarget(depId)));
    when(runDispatcher.countCases(goldenVer)).thenReturn(2); // < MIN_GOLDEN_SET_CASES (3)

    assertThatThrownBy(() -> service.startRun(courseId, draftId, UUID.randomUUID(), actor))
        .isInstanceOf(CodedException.class)
        .satisfies(error -> assertThat(((CodedException) error).code())
            .isEqualTo(CatalogCodes.LLM_CALIBRATION_GOLDEN_SET_TOO_SMALL));
  }

  @Test
  void startRun_success_enqueuesAndConsumesDraft() {
    CalibrationDraft current = createDraft(CalibrationDraftState.DRAFT, 1, "{}");
    when(authorization.requireDraftMutation(courseId, draftId, actor)).thenReturn(current);

    UUID rubricVer = UUID.randomUUID();
    UUID goldenVer = UUID.randomUUID();
    when(drafts.findResourceSelection(draftId)).thenReturn(Optional.of(new ResourceSelection(rubricVer, goldenVer, null, List.of())));

    UUID depId = UUID.randomUUID();
    when(runDispatcher.calibrationTarget()).thenReturn(Optional.of(
        new CalibrationDraftRunPort.DeploymentTarget(depId)));
    when(runDispatcher.countCases(goldenVer)).thenReturn(5);

    UUID idempotencyKey = UUID.randomUUID();
    UUID runId = UUID.randomUUID();
    CalibrationDraftRun run = new CalibrationDraftRun(runId, courseId, "COURSE", "QUEUED", 0,
        rubricVer, goldenVer, depId, null, null, "DRAFT", Instant.now(), null, null, null, null);
    when(runDispatcher.find(courseId, draftId)).thenReturn(Optional.empty());
    when(runDispatcher.create(eq(courseId), eq(draftId), any(), eq(idempotencyKey), eq(ownerId)))
        .thenReturn(run);

    CalibrationDraft consumed = createDraft(CalibrationDraftState.CONSUMED, 2, "{}");
    when(drafts.consume(draftId, 1)).thenReturn(consumed);

    var res = service.startRun(courseId, draftId, idempotencyKey, actor);

    assertThat(res.id()).isEqualTo(runId);
    verify(drafts).consume(draftId, 1);
    verify(runDispatcher).snapshot(runId);
    verify(skillProfileSnapshots).capture(any());
    verify(runDispatcher).bindEffectiveProfile(runId, profileSnapshotId);
  }

  @Test
  void startRun_idempotent_returnsExistingRun() {
    CalibrationDraft current = createDraft(CalibrationDraftState.DRAFT, 1, "{}");
    when(authorization.requireDraftMutation(courseId, draftId, actor)).thenReturn(current);

    UUID rubricVer = UUID.randomUUID();
    UUID goldenVer = UUID.randomUUID();
    when(drafts.findResourceSelection(draftId)).thenReturn(Optional.of(new ResourceSelection(rubricVer, goldenVer, null, List.of())));

    UUID depId = UUID.randomUUID();
    when(runDispatcher.calibrationTarget()).thenReturn(Optional.of(
        new CalibrationDraftRunPort.DeploymentTarget(depId)));
    when(runDispatcher.countCases(goldenVer)).thenReturn(5);

    UUID runId = UUID.randomUUID();
    CalibrationDraftRun run = new CalibrationDraftRun(runId, courseId, "COURSE", "QUEUED", 0,
        rubricVer, goldenVer, depId, null, null, "DRAFT", Instant.now(), null, null, null, null);
    when(runDispatcher.find(courseId, draftId)).thenReturn(Optional.of(run));

    var res = service.startRun(courseId, draftId, UUID.randomUUID(), actor);

    assertThat(res.id()).isEqualTo(runId);
  }

  @Test
  void adminQueries_listAndGet_requireAdminAndAudit() {
    CalibrationDraft draft = createDraft(CalibrationDraftState.DRAFT, 1, "{}");
    when(drafts.findPage(0, 10)).thenReturn(List.of(draft));
    when(drafts.countAll()).thenReturn(1L);
    when(drafts.findById(draftId)).thenReturn(Optional.of(draft));

    var page = service.listAdmin(0, 10, "audit reason", actor);
    assertThat(page.items()).hasSize(1);
    verify(audit).append(any());

    var one = service.getAdmin(draftId, "audit reason", actor);
    assertThat(one.draftId()).isEqualTo(draftId);

    assertThatThrownBy(() -> service.listAdmin(0, 10, "", actor))
        .satisfies(error -> assertAdminQueryRejected(error, "reason", "VALIDATION_REQUIRED"));
  }

  @Test
  void adminQueries_useLongOffsetForMaximumPageNumber() {
    when(drafts.findPage((long) Integer.MAX_VALUE * 100, 100)).thenReturn(List.of());
    when(drafts.countAll()).thenReturn(1L);

    var page = service.listAdmin(Integer.MAX_VALUE, 100, "audit reason", actor);

    assertThat(page.items()).isEmpty();
    assertThat(page.totalElements()).isEqualTo(1);
  }

  @Test
  void adminQueries_rejectEachInvalidParameterWithItsOwnFieldError() {
    assertThatThrownBy(() -> service.listAdmin(-1, 10, "audit reason", actor))
        .satisfies(error -> {
          assertAdminQueryRejected(error, "page", "VALIDATION_OUT_OF_RANGE");
          assertThat(((CodedException) error).errors().get(0).get("params"))
              .isEqualTo(Map.of("min", 0));
        });
    assertThatThrownBy(() -> service.listAdmin(0, 101, "audit reason", actor))
        .satisfies(error -> {
          assertAdminQueryRejected(error, "size", "VALIDATION_OUT_OF_RANGE");
          assertThat(((CodedException) error).errors().get(0).get("params"))
              .isEqualTo(Map.of("min", 1, "max", 100));
        });
    assertThatThrownBy(() -> service.listAdmin(0, 0, "audit reason", actor))
        .satisfies(error -> assertAdminQueryRejected(error, "size", "VALIDATION_OUT_OF_RANGE"));
    assertThatThrownBy(() -> service.listAdmin(0, 10, "x".repeat(501), actor))
        .satisfies(error -> {
          assertAdminQueryRejected(error, "reason", "VALIDATION_TOO_LONG");
          assertThat(((CodedException) error).errors().get(0).get("params"))
              .isEqualTo(Map.of("max", 500));
        });
    assertThatThrownBy(() -> service.getAdmin(draftId, null, actor))
        .satisfies(error -> assertAdminQueryRejected(error, "reason", "VALIDATION_REQUIRED"));
  }

  private static void assertAdminQueryRejected(Throwable error, String field, String fieldCode) {
    assertCoded(error, "VALIDATION_ERROR", HttpStatus.UNPROCESSABLE_ENTITY,
        "Administrative draft query is invalid");
    assertFieldError(error, field, fieldCode);
  }

  @Test
  void readOnlyTeacherCannotCreateOrAbandonDrafts() {
    var readOnlyAuthorization = new CalibrationResourceAuthorization(
        CourseMembershipFixtures.readOnlyTeacher(), drafts, mock(SkillAuthorizationPort.class));
    var readOnlyService = new CalibrationDraftService(
        readOnlyAuthorization, drafts, audit, skills, budget, runDispatcher);
    when(drafts.findById(draftId))
        .thenReturn(Optional.of(createDraft(CalibrationDraftState.DRAFT, 1, "{}")));

    CourseMembershipFixtures.assertWriteForbidden(
        () -> readOnlyService.create(courseId, null, "{\"key\":\"val\"}", null, actor));
    CourseMembershipFixtures.assertWriteForbidden(
        () -> readOnlyService.abandon(draftId, 1, "REASON", actor));

    verify(drafts, never()).create(any(), any());
    verify(drafts, never()).abandon(any(), anyLong());
    verifyNoInteractions(audit);
  }
}
