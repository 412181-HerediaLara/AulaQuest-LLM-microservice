package ar.edu.utn.frc.tup.piv.llm.application.calibration;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationDraftRun;
import ar.edu.utn.frc.tup.piv.llm.application.port.in.SkillManagementUseCase;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationAuditPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftPort.ResourceSelection;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftRunPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationDraftRunPort.DeploymentTarget;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationLaunchPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GoldenSetVerificationCasesPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GoldenSetVerificationCasesPort.Existing;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GoldenSetVerificationCasesPort.RubricDimension;
import ar.edu.utn.frc.tup.piv.llm.application.service.GoldenSetCoverageException;
import ar.edu.utn.frc.tup.piv.llm.application.service.GoldenSetCoverageGate;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft.DraftIdentity;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft.DraftProgress;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft.DraftScope;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft.DraftTimestamps;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraft.TargetType;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDraftState;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Decisión 13 al preparar y lanzar la calibración: el set con la rúbrica del borrador
 * debe tener cobertura de niveles antes de publicar nada. */
class CalibrationDraftLevelCoverageTest {
  private static final List<Integer> SCALE = List.of(25, 60, 90);

  private final UUID courseId = UUID.randomUUID();
  private final UUID ownerId = UUID.randomUUID();
  private final UUID draftId = UUID.randomUUID();
  private final UUID rubricVer = UUID.randomUUID();
  private final UUID goldenVer = UUID.randomUUID();
  private final UUID deployment = UUID.randomUUID();
  private final CallerIdentity actor = new CallerIdentity("gateway", ownerId, "req-1", "trace-1");

  private final CalibrationResourceAuthorization authorization = mock(CalibrationResourceAuthorization.class);
  private final CalibrationDraftPort drafts = mock(CalibrationDraftPort.class);
  private final CalibrationDraftRunPort runDispatcher = mock(CalibrationDraftRunPort.class);
  private final CalibrationLaunchPort launches = mock(CalibrationLaunchPort.class);
  private final GoldenSetVerificationCasesPort goldenSets = mock(GoldenSetVerificationCasesPort.class);
  private CalibrationDraftService service;

  @BeforeEach
  void setUp() {
    service = new CalibrationDraftService(authorization, drafts, mock(CalibrationAuditPort.class),
        mock(SkillManagementUseCase.class), mock(CalibrationBudgetService.class), runDispatcher,
        new CalibrationLaunchSupport(null, launches));
    service.setLevelCoverage(new GoldenSetCoverageGate(goldenSets));

    when(authorization.requireDraftMutation(courseId, draftId, actor)).thenReturn(draft(CalibrationDraftState.DRAFT, 1));
    when(authorization.requireDraftMutation(draftId, actor)).thenReturn(draft(CalibrationDraftState.DRAFT, 1));
    when(drafts.findResourceSelection(draftId))
        .thenReturn(Optional.of(new ResourceSelection(rubricVer, goldenVer, null, List.of())));
    when(goldenSets.dimensions(rubricVer)).thenReturn(List.of(new RubricDimension("a", SCALE)));
    when(runDispatcher.courseEvaluator(courseId))
        .thenReturn(Optional.of(new DeploymentTarget(deployment)));
    when(runDispatcher.countCases(goldenVer)).thenReturn(6);
    when(runDispatcher.find(courseId, draftId)).thenReturn(Optional.empty());
  }

  /** @param levels nivel de cada caso: 0 bajo, 1 medio, 2 alto
   * @return los casos del set tal como los lee la calibración */
  private static List<Existing> existing(int... levels) {
    List<Existing> out = new ArrayList<>();
    for (int level : levels) {
      out.add(new Existing(Map.of("a", SCALE.get(level)), null));
    }
    return out;
  }

  private CalibrationDraft draft(CalibrationDraftState state, long revision) {
    Instant now = Instant.now();
    return new CalibrationDraft(
        new DraftIdentity(draftId, new DraftScope(courseId, null), TargetType.COURSE, ownerId),
        new DraftProgress(revision, state, "{}"),
        new DraftTimestamps(now, now, state == CalibrationDraftState.CONSUMED ? now : null));
  }

  @Test
  void startRunRejectsASixCaseSetWithoutCoverageBeforePublishingOrQueueing() {
    when(goldenSets.cases(goldenVer)).thenReturn(existing(0, 0, 0, 0, 0, 0));

    assertThatThrownBy(() -> service.startRun(courseId, draftId, UUID.randomUUID(), actor))
        .isInstanceOf(GoldenSetCoverageException.class);
    verifyNoInteractions(launches);
    verify(runDispatcher, never()).create(any(), any(), any(), any(), any());
  }

  @Test
  void startRunPublishesWhenTheSetCoversEveryLevel() {
    when(goldenSets.cases(goldenVer)).thenReturn(existing(0, 0, 1, 1, 2, 2));
    when(runDispatcher.create(eq(courseId), eq(draftId), any(), any(), eq(ownerId)))
        .thenReturn(new CalibrationDraftRun(UUID.randomUUID(), courseId, "COURSE", "QUEUED", 0,
            rubricVer, goldenVer, deployment, null, null, "DRAFT", Instant.now(), null, null, null, null));
    when(drafts.consume(draftId, 1)).thenReturn(draft(CalibrationDraftState.CONSUMED, 2));

    service.startRun(courseId, draftId, UUID.randomUUID(), actor);

    verify(launches).publishDraftVersions(courseId, rubricVer, goldenVer, actor);
  }

  @Test
  void theDraftSelectionSavesEvenWithoutCoverageBecauseTheBlockIsOnlyAtStartRun() {
    when(goldenSets.cases(goldenVer)).thenReturn(existing(0, 0, 0, 0, 0, 0));
    when(drafts.update(eq(draftId), eq(1L), eq("{}"), any()))
        .thenReturn(draft(CalibrationDraftState.DRAFT, 2));

    service.update(draftId, 1, "{}", new ResourceSelection(rubricVer, goldenVer, null, List.of()), actor);

    verify(drafts).update(eq(draftId), eq(1L), eq("{}"), any());
    verifyNoInteractions(launches);
  }
}
