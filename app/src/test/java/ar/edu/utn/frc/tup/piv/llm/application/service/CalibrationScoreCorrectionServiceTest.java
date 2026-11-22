package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CalibrationConflictException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuditRecordPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationRunExecutionPort.ReusedCase;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationScoreCorrectionPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationScoreCorrectionPort.CaseRef;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationScoreCorrectionPort.RunRef;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationScoreCorrectionService.ConfirmationRequiredException;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.CourseGoldenSetVersion;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Reglas de la corrección de puntajes: estados, confirmación mayor a 20,
 * procedencia, reintento solo de casos fallidos o inestables e idempotencia. */
class CalibrationScoreCorrectionServiceTest {
  private CalibrationScoreCorrectionPort corrections;
  private CourseGoldenSetService goldenSets;
  private AuditRecordPort audit;
  private CalibrationScoreCorrectionService service;
  private final ObjectMapper json = new ObjectMapper();
  private final UUID courseId = UUID.randomUUID();
  private final UUID runId = UUID.randomUUID();
  private final UUID golden = UUID.randomUUID();
  private final UUID caseId = UUID.randomUUID();
  private final UUID actorId = UUID.randomUUID();
  private final CallerIdentity actor = new CallerIdentity("svc", actorId, "req-1", null);

  @BeforeEach
  void setUp() {
    corrections = mock(CalibrationScoreCorrectionPort.class);
    goldenSets = mock(CourseGoldenSetService.class);
    audit = mock(AuditRecordPort.class);
    service = new CalibrationScoreCorrectionService(corrections, goldenSets, audit, json,
        new ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationRepetitionProperties(3));
  }

  @Test
  void rejectsRunThatIsStillRunning() {
    when(corrections.findRun(courseId, runId)).thenReturn(Optional.of(run("RUNNING", "COURSE", golden)));

    var failure = assertThrows(CalibrationConflictException.class,
        () -> service.reVerdict(courseId, runId, null, actor));

    assertEquals("CALIBRATION_RUN_NOT_FINISHED", failure.code());
    verify(corrections, never()).createDerivedRun(any());
  }

  @Test
  void rejectsPlatformStageRuns() {
    when(corrections.findRun(courseId, runId)).thenReturn(Optional.of(run("PASSED", "PLATFORM", golden)));

    var failure = assertThrows(CalibrationConflictException.class,
        () -> service.reVerdict(courseId, runId, null, actor));

    assertEquals("CALIBRATION_STAGE_NOT_SUPPORTED", failure.code());
  }

  @Test
  void reportsMissingRunAsNotFound() {
    when(corrections.findRun(courseId, runId)).thenReturn(Optional.empty());

    assertThrows(ResourceNotFoundException.class, () -> service.reVerdict(courseId, runId, null, actor));
  }

  @Test
  void requiresConfirmationWhenAReferenceMovesMoreThanTwentyPoints() {
    stubFinishedRun(Map.of("A", 50, "B", 60));

    var failure = assertThrows(ConfirmationRequiredException.class,
        () -> service.correctReferenceScores(courseId, runId, caseId, Map.of("A", 25, "B", 62),
            new CalibrationScoreCorrectionService.Submission(false, null, actor)));

    assertEquals(1, failure.differences().size());
    assertEquals("A", failure.differences().get(0).dimension());
    assertEquals(25, failure.differences().get(0).difference());
    verifyNoInteractions(goldenSets);
    verify(corrections, never()).createDerivedRun(any());
  }

  @Test
  void correctionWithConfirmationCreatesNewGoldenVersionAndDerivedRun() {
    UUID next = UUID.randomUUID();
    UUID nextCase = UUID.randomUUID();
    UUID derived = UUID.randomUUID();
    stubFinishedRun(Map.of("A", 50, "B", 60));
    when(corrections.cases(golden)).thenReturn(List.of(caseRef(caseId, 1, Map.of("A", 50, "B", 60))));
    when(corrections.cases(next)).thenReturn(List.of(caseRef(nextCase, 1, Map.of("A", 50, "B", 60))));
    when(goldenSets.createNextVersion(eq(courseId), eq(golden), eq(actor))).thenReturn(version(next));
    when(corrections.createDerivedRun(derivedRequest(runId, next, null)))
        .thenReturn(derived);
    when(corrections.findRun(courseId, derived)).thenReturn(Optional.of(runFor(derived, "QUEUED", "COURSE", next)));

    var result = service.correctReferenceScores(courseId, runId, caseId, Map.of("A", 30, "B", 60),
        new CalibrationScoreCorrectionService.Submission(true, null, actor));

    assertEquals(derived, result.runId());
    assertEquals(runId, result.parentRunId());
    assertEquals(next, result.goldenSetVersionId());
    verify(goldenSets).updateCase(eq(courseId), eq(next), eq(nextCase), any(), eq(actor));
    verify(goldenSets).publishCorrection(courseId, next, actor);
    verify(corrections).repointOpenDrafts(courseId, golden, next);
    verify(audit).record(eq("calibration.score_corrected"), any(), eq(derived), eq(actor), any());
  }

  @Test
  void acceptingModelScoresOfUnevaluatedCaseIsAConflict() {
    stubFinishedRun(Map.of("A", 50, "B", 60));
    when(corrections.savedOutput(runId, caseId)).thenReturn(Optional.empty());

    var failure = assertThrows(CalibrationConflictException.class,
        () -> service.acceptModelScores(courseId, runId, caseId,
            new CalibrationScoreCorrectionService.Submission(false, null, actor)));

    assertEquals("CALIBRATION_CASE_NOT_EVALUATED", failure.code());
  }

  @Test
  void acceptingAllWithoutAnyOutputIsAConflict() {
    stubFinishedRun(Map.of("A", 50, "B", 60));
    when(corrections.cases(golden)).thenReturn(List.of(caseRef(caseId, 1, Map.of("A", 50, "B", 60))));
    when(corrections.savedOutput(runId, caseId)).thenReturn(Optional.empty());

    var failure = assertThrows(CalibrationConflictException.class,
        () -> service.acceptModelScores(courseId, runId, null,
            new CalibrationScoreCorrectionService.Submission(false, null, actor)));

    assertEquals("CALIBRATION_NOTHING_TO_ACCEPT", failure.code());
  }

  @Test
  void retryRejectsCaseThatSucceededStably() {
    stubFinishedRun(Map.of("A", 50, "B", 60));
    when(corrections.savedOutput(runId, caseId)).thenReturn(Optional.of(
        new ReusedCase(Map.of("A", 50, "B", 60), List.of(Map.of("A", 50, "B", 60), Map.of("A", 52, "B", 61)))));
    when(corrections.cases(golden)).thenReturn(List.of(caseRef(caseId, 1, Map.of("A", 50, "B", 60))));

    var failure = assertThrows(CalibrationConflictException.class,
        () -> service.retryCase(courseId, runId, caseId, null, actor));

    assertEquals("CALIBRATION_CASE_NOT_RETRIABLE", failure.code());
  }

  @Test
  void retryOfFailedCaseReusesGoldenVersionAndReevaluatesOnlyThatCase() {
    UUID derived = UUID.randomUUID();
    stubFinishedRun(Map.of("A", 50, "B", 60));
    when(corrections.savedOutput(runId, caseId)).thenReturn(Optional.empty());
    when(corrections.cases(golden)).thenReturn(List.of(caseRef(caseId, 2, Map.of("A", 50, "B", 60))));
    when(corrections.createDerivedRun(derivedRequest(runId, golden, List.of(2))))
        .thenReturn(derived);
    when(corrections.findRun(courseId, derived)).thenReturn(Optional.of(runFor(derived, "QUEUED", "COURSE", golden)));
    when(corrections.casesToReevaluate(derived)).thenReturn(1);

    var result = service.retryCase(courseId, runId, caseId, null, actor);

    assertEquals(1, result.casesToReevaluate());
    assertEquals(golden, result.goldenSetVersionId());
    verify(goldenSets, never()).createNextVersion(any(), any(), any());
  }

  @Test
  void reVerdictWithSameKeyReturnsExistingDerivedRunWithoutCreatingAnother() {
    UUID existing = UUID.randomUUID();
    UUID key = UUID.randomUUID();
    stubFinishedRun(Map.of("A", 50, "B", 60));
    when(corrections.derivedRunForKey(courseId, key)).thenReturn(Optional.of(existing));
    when(corrections.findRun(courseId, existing)).thenReturn(Optional.of(runFor(existing, "QUEUED", "COURSE", golden)));

    var result = service.reVerdict(courseId, runId, key, actor);

    assertEquals(existing, result.runId());
    verify(corrections, never()).createDerivedRun(any());
  }

  @Test
  void reVerdictWithoutChangesKeepsGoldenVersionAndNeverTouchesGoldenSets() {
    UUID derived = UUID.randomUUID();
    stubFinishedRun(Map.of("A", 50, "B", 60));
    when(corrections.createDerivedRun(derivedRequest(runId, golden, null)))
        .thenReturn(derived);
    when(corrections.findRun(courseId, derived)).thenReturn(Optional.of(runFor(derived, "QUEUED", "COURSE", golden)));

    service.reVerdict(courseId, runId, null, actor);

    verifyNoInteractions(goldenSets);
    verify(corrections, never()).repointOpenDrafts(any(), any(), any());
  }

  @Test
  void batchCreatesOneDerivedRunAndOneGoldenCloneForAllCases() {
    UUID next = UUID.randomUUID();
    UUID derived = UUID.randomUUID();
    UUID secondCase = UUID.randomUUID();
    stubFinishedRun(Map.of("A", 50, "B", 60));
    when(corrections.cases(golden)).thenReturn(List.of(
        caseRef(caseId, 1, Map.of("A", 50, "B", 60)), caseRef(secondCase, 2, Map.of("A", 50, "B", 60))));
    when(corrections.cases(next)).thenReturn(List.of(
        caseRef(UUID.randomUUID(), 1, Map.of("A", 50, "B", 60)),
        caseRef(UUID.randomUUID(), 2, Map.of("A", 50, "B", 60))));
    when(goldenSets.createNextVersion(eq(courseId), eq(golden), eq(actor))).thenReturn(version(next));
    when(corrections.createDerivedRun(derivedRequest(runId, next, null))).thenReturn(derived);
    when(corrections.findRun(courseId, derived)).thenReturn(Optional.of(runFor(derived, "QUEUED", "COURSE", next)));

    var result = service.correctReferenceScoresBatch(courseId, runId,
        List.of(new CalibrationScoreCorrectionService.CaseScores(caseId, Map.of("A", 30, "B", 60)),
            new CalibrationScoreCorrectionService.CaseScores(secondCase, Map.of("A", 50, "B", 60))),
        new CalibrationScoreCorrectionService.Submission(false, UUID.randomUUID(), actor));

    assertEquals(derived, result.runId());
    assertEquals(next, result.goldenSetVersionId());
    verify(goldenSets, times(1)).createNextVersion(courseId, golden, actor);
    verify(goldenSets, times(2)).updateCase(eq(courseId), eq(next), any(), any(), eq(actor));
    verify(goldenSets, times(1)).publishCorrection(courseId, next, actor);
    verify(corrections, times(1)).createDerivedRun(any());
  }

  @Test
  void batchAsksConfirmationForEveryCaseOverTwentyPointsAndChangesNothing() {
    UUID secondCase = UUID.randomUUID();
    stubFinishedRun(Map.of("A", 50, "B", 60));
    when(corrections.cases(golden)).thenReturn(List.of(
        caseRef(caseId, 1, Map.of("A", 50, "B", 60)), caseRef(secondCase, 2, Map.of("A", 50, "B", 60))));

    var failure = assertThrows(ConfirmationRequiredException.class,
        () -> service.correctReferenceScoresBatch(courseId, runId,
            List.of(new CalibrationScoreCorrectionService.CaseScores(caseId, Map.of("A", 25, "B", 60)),
                new CalibrationScoreCorrectionService.CaseScores(secondCase, Map.of("A", 90, "B", 60))),
            new CalibrationScoreCorrectionService.Submission(false, UUID.randomUUID(), actor)));

    assertEquals(2, failure.differences().size());
    verifyNoInteractions(goldenSets);
    verify(corrections, never()).createDerivedRun(any());
  }

  @Test
  void batchRejectsRepeatedCaseEmptyBatchAndMissingCriteriaAsValidation() {
    stubFinishedRun(Map.of("A", 50, "B", 60));
    var submission = new CalibrationScoreCorrectionService.Submission(false, UUID.randomUUID(), actor);

    var repeated = assertThrows(ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException.class,
        () -> service.correctReferenceScoresBatch(courseId, runId, List.of(
            new CalibrationScoreCorrectionService.CaseScores(caseId, Map.of("A", 50, "B", 60)),
            new CalibrationScoreCorrectionService.CaseScores(caseId, Map.of("A", 50, "B", 60))), submission));
    var empty = assertThrows(ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException.class,
        () -> service.correctReferenceScoresBatch(courseId, runId, List.of(), submission));
    var missing = assertThrows(ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException.class,
        () -> service.correctReferenceScoresBatch(courseId, runId, List.of(
            new CalibrationScoreCorrectionService.CaseScores(caseId, Map.of("A", 50))), submission));

    assertEquals("VALIDATION_ERROR", repeated.code());
    assertEquals("VALIDATION_ERROR", empty.code());
    assertEquals("VALIDATION_ERROR", missing.code());
    verifyNoInteractions(goldenSets);
    verify(corrections, never()).createDerivedRun(any());
  }

  @Test
  void batchRejectsCaseThatIsNotPartOfTheRun() {
    stubFinishedRun(Map.of("A", 50, "B", 60));

    assertThrows(ResourceNotFoundException.class,
        () -> service.correctReferenceScoresBatch(courseId, runId, List.of(
            new CalibrationScoreCorrectionService.CaseScores(UUID.randomUUID(), Map.of("A", 50, "B", 60))),
            new CalibrationScoreCorrectionService.Submission(false, UUID.randomUUID(), actor)));
    verify(corrections, never()).createDerivedRun(any());
  }

  private void stubFinishedRun(Map<String, Integer> reference) {
    when(corrections.findRun(courseId, runId)).thenReturn(Optional.of(run("PASSED", "COURSE", golden)));
    when(corrections.cases(golden)).thenReturn(List.of(caseRef(caseId, 1, reference)));
    when(corrections.findRun(eq(courseId), any())).thenAnswer(invocation -> {
      UUID id = invocation.getArgument(1);
      return id.equals(runId) ? Optional.of(run("PASSED", "COURSE", golden))
          : Optional.of(runFor(id, "QUEUED", "COURSE", golden));
    });
  }

  private RunRef run(String state, String stage, UUID goldenVersion) {
    return runFor(runId, state, stage, goldenVersion);
  }

  private RunRef runFor(UUID id, String state, String stage, UUID goldenVersion) {
    return new RunRef(new CalibrationScoreCorrectionPort.RunMeta(id, state, stage, 7L, null),
        new CalibrationScoreCorrectionPort.RunTargets(goldenVersion, UUID.randomUUID(), UUID.randomUUID(), null));
  }

  private CalibrationScoreCorrectionPort.DerivedRunRequest derivedRequest(UUID parent, UUID goldenVersion,
      List<Integer> rerunOrders) {
    return argThat(request -> request != null && courseId.equals(request.courseId())
        && parent.equals(request.parentRunId()) && goldenVersion.equals(request.goldenSetVersionId())
        && java.util.Objects.equals(rerunOrders, request.rerunCaseOrders())
        && actorId.equals(request.actorId()));
  }

  private CaseRef caseRef(UUID id, int order, Map<String, Integer> reference) {
    Map<String, String> sources = new java.util.LinkedHashMap<>();
    reference.keySet().forEach(dimension -> sources.put(dimension, "TEACHER"));
    return new CaseRef(id, order,
        new CalibrationScoreCorrectionPort.CaseContent(json.createObjectNode(), json.createObjectNode(),
            json.createObjectNode(), "autor"),
        new CalibrationScoreCorrectionPort.CaseScores(reference, json.createObjectNode(), sources));
  }

  private CourseGoldenSetVersion version(UUID id) {
    return new CourseGoldenSetVersion(id, UUID.randomUUID(), 2, "DRAFT", golden, null, List.of());
  }
}
