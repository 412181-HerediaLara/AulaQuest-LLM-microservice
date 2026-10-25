package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.springframework.http.HttpStatus;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationRunView;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuditRecordPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationHierarchyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ChallengeSubcalibrationPort;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDimensionOverride;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.ChallengeOverlay;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CourseBaseline;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Calibración propia de un desafío: requisitos, activación y vuelta a heredar (D-07 a D-11). */
class ChallengeSubcalibrationServiceTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID CHALLENGE = UUID.randomUUID();
  private static final UUID COURSE_RUN = UUID.randomUUID();
  private static final UUID OWN_RUN = UUID.randomUUID();
  private static final UUID BASELINE = UUID.randomUUID();
  private static final UUID RUBRIC = UUID.randomUUID();
  private static final UUID OWN_GOLDEN = UUID.randomUUID();
  private static final UUID MODEL = UUID.randomUUID();
  private static final CallerIdentity TEACHER = CallerIdentity.ofUser(UUID.randomUUID(), "req", null);

  private final CalibrationHierarchyPort hierarchy = mock(CalibrationHierarchyPort.class);
  private final ChallengeSubcalibrationPort subcalibrations = mock(ChallengeSubcalibrationPort.class);
  private final CalibrationRunService runs = mock(CalibrationRunService.class);
  private final AuditRecordPort audit = mock(AuditRecordPort.class);
  private final CourseEvaluatorCalibrationService evaluators = mock(CourseEvaluatorCalibrationService.class);
  private final ChallengeSubcalibrationService service =
      new ChallengeSubcalibrationService(hierarchy, subcalibrations, runs, audit, evaluators);

  private static ChallengeOverlay overlay(UUID baseline, List<CalibrationDimensionOverride> dimensions) {
    return new ChallengeOverlay(UUID.randomUUID(), COURSE, CHALLENGE, baseline, "REVIEW_REQUIRED", 2L,
        "REPLACED", List.of(), dimensions, OWN_GOLDEN);
  }

  private ChallengeSubcalibrationService.Start start() {
    return new ChallengeSubcalibrationService.Start(COURSE, CHALLENGE, UUID.randomUUID(), TEACHER);
  }

  private void activeCourseWithBaseline() {
    when(subcalibrations.activeCourseRun(COURSE)).thenReturn(Optional.of(COURSE_RUN));
    when(hierarchy.findBaseline(COURSE, COURSE_RUN))
        .thenReturn(Optional.of(new CourseBaseline(BASELINE, COURSE, COURSE_RUN, RUBRIC, UUID.randomUUID(), null)));
  }

  @Test
  void theOwnRunUsesTheCourseRubricAndTheChallengeGoldenSet() {
    var draft = overlay(BASELINE, List.of());
    when(hierarchy.findOverlay(COURSE, CHALLENGE)).thenReturn(Optional.of(draft));
    activeCourseWithBaseline();
    var queued = new CalibrationRunView(new CalibrationRunView.Identity(OWN_RUN, COURSE, "COURSE"),
        new CalibrationRunView.Progress("QUEUED", 0), new CalibrationRunView.Targets(RUBRIC, OWN_GOLDEN, MODEL),
        new CalibrationRunView.Metrics(null, null),
        new CalibrationRunView.Audit("MANUAL", Instant.now(), null, null, null, null));
    when(runs.enqueue(any())).thenReturn(queued);
    when(evaluators.courseEvaluator(COURSE)).thenReturn(Optional.of(MODEL));

    assertThat(service.start(start())).isSameAs(queued);

    verify(runs).enqueue(argThat(request -> RUBRIC.equals(request.rubricVersionId())
        && OWN_GOLDEN.equals(request.goldenSetVersionId()) && MODEL.equals(request.modelDeploymentId())));
    verify(subcalibrations).markChallengeScope(OWN_RUN);
    verify(subcalibrations).recordRun(COURSE, CHALLENGE, draft.id(), OWN_RUN, TEACHER.delegatedUserId());
  }

  @Test
  void anOwnRunNeedsADraftOnlyGoldenSetChangesAnActiveCourseAndTheCurrentBaseline() {
    assertThatThrownBy(() -> service.start(start())).hasMessageContaining("borrador");

    when(hierarchy.findOverlay(COURSE, CHALLENGE)).thenReturn(
        Optional.of(overlay(BASELINE, List.of(new CalibrationDimensionOverride("CLARITY", BigDecimal.TEN)))));
    assertThatThrownBy(() -> service.start(start())).hasMessageContaining("Golden Set");

    when(hierarchy.findOverlay(COURSE, CHALLENGE)).thenReturn(Optional.of(overlay(BASELINE, List.of())));
    assertThatThrownBy(() -> service.start(start())).hasMessageContaining("calibración activa");

    activeCourseWithBaseline();
    when(hierarchy.findOverlay(COURSE, CHALLENGE)).thenReturn(Optional.of(overlay(UUID.randomUUID(), List.of())));
    assertThatThrownBy(() -> service.start(start())).hasMessageContaining("rebase");

    when(hierarchy.findOverlay(COURSE, CHALLENGE)).thenReturn(Optional.of(overlay(BASELINE, List.of())));
    assertThatThrownBy(() -> service.start(start())).hasMessageContaining("candidato");

    when(hierarchy.findBaseline(COURSE, COURSE_RUN)).thenReturn(Optional.empty());
    assertThatThrownBy(() -> service.start(start()))
        .satisfies(error -> assertCoded(error, "CALIBRATION_PRECONDITION_REQUIRED", HttpStatus.CONFLICT));
    verify(runs, never()).enqueue(any());
  }

  @Test
  void withoutACourseEvaluatorTheGlobalCandidateIsCalibrated() {
    when(hierarchy.findOverlay(COURSE, CHALLENGE)).thenReturn(Optional.of(overlay(BASELINE, List.of())));
    activeCourseWithBaseline();
    when(subcalibrations.calibrationTarget()).thenReturn(Optional.of(MODEL));
    when(runs.enqueue(any())).thenReturn(new CalibrationRunView(new CalibrationRunView.Identity(OWN_RUN, COURSE, "COURSE"),
        new CalibrationRunView.Progress("QUEUED", 0), new CalibrationRunView.Targets(RUBRIC, OWN_GOLDEN, MODEL),
        new CalibrationRunView.Metrics(null, null),
        new CalibrationRunView.Audit("MANUAL", Instant.now(), null, null, null, null)));

    service.start(start());

    verify(runs).enqueue(argThat(request -> MODEL.equals(request.modelDeploymentId())));
  }

  @Test
  void onlyAPassedOwnRunIsActivated() {
    when(subcalibrations.runState(COURSE, CHALLENGE, OWN_RUN)).thenReturn(Optional.empty());
    assertThatThrownBy(() -> service.activate(COURSE, CHALLENGE, OWN_RUN, TEACHER))
        .isInstanceOf(ResourceNotFoundException.class);

    when(subcalibrations.runState(COURSE, CHALLENGE, OWN_RUN)).thenReturn(Optional.of("FAILED"));
    assertThatThrownBy(() -> service.activate(COURSE, CHALLENGE, OWN_RUN, TEACHER)).hasMessageContaining("FAILED");

    when(subcalibrations.runState(COURSE, CHALLENGE, OWN_RUN)).thenReturn(Optional.of("PASSED"));
    when(subcalibrations.govern(COURSE, CHALLENGE, OWN_RUN)).thenReturn(true);
    service.activate(COURSE, CHALLENGE, OWN_RUN, TEACHER);

    verify(subcalibrations).activeSlot(COURSE, CHALLENGE, OWN_RUN);
    verify(audit).record(eq("calibration.challenge-activated"), eq("calibration-run"), eq(OWN_RUN), eq(TEACHER),
        argThat(details -> details.contains(CHALLENGE.toString())));
  }

  @Test
  void aChallengeWithGradedAttemptsKeepsItsCalibration() {
    when(subcalibrations.runState(COURSE, CHALLENGE, OWN_RUN)).thenReturn(Optional.of("PASSED"));
    when(subcalibrations.govern(COURSE, CHALLENGE, OWN_RUN)).thenReturn(false);
    assertThatThrownBy(() -> service.activate(COURSE, CHALLENGE, OWN_RUN, TEACHER))
        .hasMessageContaining("intentos calificados");

    when(subcalibrations.activeCourseRun(COURSE)).thenReturn(Optional.of(COURSE_RUN));
    when(subcalibrations.govern(COURSE, CHALLENGE, COURSE_RUN)).thenReturn(false);
    assertThatThrownBy(() -> service.inherit(COURSE, CHALLENGE, TEACHER)).hasMessageContaining("intentos calificados");
    verify(subcalibrations, never()).activeSlot(any(), any(), any());
  }

  @Test
  void goingBackToInheritUsesTheActiveCourseCalibration() {
    assertThatThrownBy(() -> service.inherit(COURSE, CHALLENGE, TEACHER)).hasMessageContaining("heredar");

    when(subcalibrations.activeCourseRun(COURSE)).thenReturn(Optional.of(COURSE_RUN));
    when(subcalibrations.govern(COURSE, CHALLENGE, COURSE_RUN)).thenReturn(true);
    service.inherit(COURSE, CHALLENGE, TEACHER);

    verify(subcalibrations).activeSlot(COURSE, CHALLENGE, null);
    verify(audit).record(eq("calibration.challenge-inherits-course"), eq("calibration-run"), eq(COURSE_RUN),
        eq(TEACHER), any());
  }

  @Test
  void theGoverningCalibrationIsTheOwnOneTheCourseOneOrNone() {
    assertThat(service.governing(COURSE, CHALLENGE))
        .isEqualTo(new ChallengeSubcalibrationService.Governing(ChallengeSubcalibrationService.Source.NONE, null));

    when(subcalibrations.activeCourseRun(COURSE)).thenReturn(Optional.of(COURSE_RUN));
    assertThat(service.governing(COURSE, CHALLENGE)).isEqualTo(
        new ChallengeSubcalibrationService.Governing(ChallengeSubcalibrationService.Source.COURSE, COURSE_RUN));

    when(subcalibrations.activeRun(COURSE, CHALLENGE)).thenReturn(Optional.of(OWN_RUN));
    assertThat(service.governing(COURSE, CHALLENGE)).isEqualTo(
        new ChallengeSubcalibrationService.Governing(ChallengeSubcalibrationService.Source.CHALLENGE, OWN_RUN));
  }

  private static void assertCoded(Throwable error, String code, HttpStatus status) {
    assertThat(error).isInstanceOfSatisfying(CodedException.class, coded -> {
      assertThat(coded.code()).isEqualTo(code);
      assertThat(LlmErrorCode.statusOf(coded)).isEqualTo(status);
      assertThat(coded.getMessage())
          .isEqualTo("La operación de verificación de calibración no pudo completarse.");
    });
  }
}
