package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.springframework.http.HttpStatus;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.application.model.ChallengeCalibrationDraft;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationHierarchyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.SkillVersionPort;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDimensionOverride;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.ChallengeOverlay;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CourseBaseline;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** Covers challenge calibration draft guards, creation and revision updates. */
class ChallengeCalibrationServiceTest {
  @Test
  void createsReviewRequiredOverlayFromCourseBaseline() {
    var hierarchy = mock(CalibrationHierarchyPort.class);
    UUID course = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    UUID run = UUID.randomUUID();
    var baseline = new CourseBaseline(UUID.randomUUID(), course, run, UUID.randomUUID(),
        UUID.randomUUID(), "hash");
    when(hierarchy.findBaseline(course, run)).thenReturn(Optional.of(baseline));
    var saved = new ChallengeOverlay(UUID.randomUUID(), course, challenge, baseline.id(),
        "REVIEW_REQUIRED", 1, "INHERITED");
    when(hierarchy.saveOverlay(any(), any())).thenReturn(saved);

    var result = service(hierarchy).create(course, challenge,
        run, ACTOR);

    assertThat(result.state()).isEqualTo("REVIEW_REQUIRED");
    verify(hierarchy).saveOverlay(any(), any());
  }

  @Test
  void updatesExistingDraftWithoutChangingItsIdentityOrBaseline() {
    var hierarchy = mock(CalibrationHierarchyPort.class);
    UUID course = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    UUID baseline = UUID.randomUUID();
    var current = new ChallengeOverlay(UUID.randomUUID(), course, challenge, baseline,
        "READY", 3, "DERIVED");
    when(hierarchy.findOverlay(course, challenge)).thenReturn(Optional.of(current));
    when(hierarchy.saveOverlay(any(), any())).thenAnswer(invocation -> invocation.getArgument(0));

    var result = service(hierarchy).update(course, challenge,
        new ChallengeCalibrationDraft(List.of(), List.of(), null), ACTOR);

    assertThat(result.id()).isEqualTo(current.id());
    assertThat(result.baselineId()).isEqualTo(baseline);
    assertThat(result.revision()).isEqualTo(4);
    assertThat(result.state()).isEqualTo("REVIEW_REQUIRED");
  }

  @Test
  void rejectsMissingBaseline() {
    var hierarchy = mock(CalibrationHierarchyPort.class);
    UUID course = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    UUID run = UUID.randomUUID();
    when(hierarchy.findBaseline(course, run)).thenReturn(Optional.empty());
    assertThatThrownBy(() -> service(hierarchy).create(course, challenge,
        run, ACTOR))
        .satisfies(error -> assertCoded(error, "CALIBRATION_PRECONDITION_REQUIRED", HttpStatus.CONFLICT));
  }

  @Test
  void rejectsExpiredDraftWhenOverlayIsMissing() {
    var hierarchy = mock(CalibrationHierarchyPort.class);
    UUID course = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    when(hierarchy.findOverlay(course, challenge)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service(hierarchy).update(course,
        challenge, new ChallengeCalibrationDraft(List.of(), List.of(), null), ACTOR))
        .satisfies(error -> assertCoded(error, "CALIBRATION_DRAFT_EXPIRED", HttpStatus.CONFLICT));
  }

  private static final CallerIdentity ACTOR = new CallerIdentity("llm-service", UUID.randomUUID(), "req", null);

  private static ChallengeCalibrationService service(CalibrationHierarchyPort hierarchy) {
    return new ChallengeCalibrationService(hierarchy, mock(SkillVersionPort.class));
  }

  /** A stored overlay on a baseline calibrated with {@code baselineGoldenSet}, currently using {@code current}. */
  private record Scenario(CalibrationHierarchyPort hierarchy, UUID course, UUID challenge, UUID baselineId,
      UUID baselineGoldenSet, ChallengeOverlay stored) { }

  private static Scenario scenario(String mode, UUID currentGoldenSet, UUID baselineGoldenSet) {
    var hierarchy = mock(CalibrationHierarchyPort.class);
    UUID course = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    UUID baselineId = UUID.randomUUID();
    var stored = new ChallengeOverlay(UUID.randomUUID(), course, challenge, baselineId, "READY", 3, mode,
        List.of(), List.of(new CalibrationDimensionOverride("AUTONOMY", java.math.BigDecimal.TEN)),
        currentGoldenSet);
    when(hierarchy.findOverlay(course, challenge)).thenReturn(Optional.of(stored));
    when(hierarchy.findBaselineGoldenSet(course, baselineId)).thenReturn(Optional.of(baselineGoldenSet));
    when(hierarchy.saveOverlay(any(), any())).thenAnswer(invocation -> invocation.getArgument(0));
    return new Scenario(hierarchy, course, challenge, baselineId, baselineGoldenSet, stored);
  }

  private static ChallengeOverlay updateWithGoldenSet(Scenario scenario, UUID requested) {
    return service(scenario.hierarchy()).update(scenario.course(), scenario.challenge(),
        new ChallengeCalibrationDraft(List.of(), List.of(), requested), ACTOR);
  }

  @Test
  void newOverlayInheritsTheGoldenSetOfTheBaseline() {
    var hierarchy = mock(CalibrationHierarchyPort.class);
    UUID course = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    UUID run = UUID.randomUUID();
    UUID baselineGoldenSet = UUID.randomUUID();
    var baseline = new CourseBaseline(UUID.randomUUID(), course, run, UUID.randomUUID(), baselineGoldenSet, "hash");
    when(hierarchy.findBaseline(course, run)).thenReturn(Optional.of(baseline));
    when(hierarchy.saveOverlay(any(), any())).thenAnswer(invocation -> invocation.getArgument(0));

    var created = service(hierarchy).create(course, challenge,
        run, ACTOR);

    assertThat(created.goldenSetVersionId()).isEqualTo(baselineGoldenSet);
    assertThat(created.goldenSetMode()).isEqualTo("INHERITED");
  }

  @Test
  void choosingAnotherPublishedGoldenSetReplacesTheInheritedOne() {
    UUID baselineSet = UUID.randomUUID();
    UUID chosen = UUID.randomUUID();
    var scenario = scenario("INHERITED", baselineSet, baselineSet);
    when(scenario.hierarchy().isPublishedCourseGoldenSet(scenario.course(), chosen)).thenReturn(true);

    var result = updateWithGoldenSet(scenario, chosen);

    assertThat(result.goldenSetVersionId()).isEqualTo(chosen);
    assertThat(result.goldenSetMode()).isEqualTo("REPLACED");
    assertThat(result.revision()).isEqualTo(4);
    assertThat(result.state()).isEqualTo("REVIEW_REQUIRED");
  }

  @Test
  void choosingTheBaselineGoldenSetAgainGoesBackToInherited() {
    UUID baselineSet = UUID.randomUUID();
    var scenario = scenario("REPLACED", UUID.randomUUID(), baselineSet);
    when(scenario.hierarchy().isPublishedCourseGoldenSet(scenario.course(), baselineSet)).thenReturn(true);

    var result = updateWithGoldenSet(scenario, baselineSet);

    assertThat(result.goldenSetVersionId()).isEqualTo(baselineSet);
    assertThat(result.goldenSetMode()).isEqualTo("INHERITED");
  }

  @Test
  void rejectsAGoldenSetThatIsNotPublishedInTheCourseAndSavesNothing() {
    UUID baselineSet = UUID.randomUUID();
    UUID unavailable = UUID.randomUUID();
    var scenario = scenario("INHERITED", baselineSet, baselineSet);
    when(scenario.hierarchy().isPublishedCourseGoldenSet(scenario.course(), unavailable)).thenReturn(false);

    assertThatThrownBy(() -> updateWithGoldenSet(scenario, unavailable))
        .satisfies(error -> assertCoded(
            error, "CALIBRATION_GOLDEN_SET_NOT_AVAILABLE", HttpStatus.UNPROCESSABLE_ENTITY));
    verify(scenario.hierarchy(), never()).saveOverlay(any(), any());
  }

  @Test
  void aDraftWithoutGoldenSetKeepsTheCurrentChoice() {
    UUID baselineSet = UUID.randomUUID();
    UUID current = UUID.randomUUID();
    var scenario = scenario("REPLACED", current, baselineSet);

    var result = updateWithGoldenSet(scenario, null);

    assertThat(result.goldenSetVersionId()).isEqualTo(current);
    assertThat(result.goldenSetMode()).isEqualTo("REPLACED");
  }

  @Test
  void omittedSkillsAndDimensionsAreKeptInsteadOfFailing() {
    var scenario = scenario("INHERITED", UUID.randomUUID(), UUID.randomUUID());

    var result = service(scenario.hierarchy()).update(scenario.course(),
        scenario.challenge(), new ChallengeCalibrationDraft(null, null, null), ACTOR);

    assertThat(result.dimensions()).isEqualTo(scenario.stored().dimensions());
    assertThat(result.skills()).isEqualTo(scenario.stored().skills());
  }

  @Test
  void theGoldenSetTravelsToPersistence() {
    UUID baselineSet = UUID.randomUUID();
    UUID chosen = UUID.randomUUID();
    var scenario = scenario("INHERITED", baselineSet, baselineSet);
    when(scenario.hierarchy().isPublishedCourseGoldenSet(scenario.course(), chosen)).thenReturn(true);

    updateWithGoldenSet(scenario, chosen);

    var saved = ArgumentCaptor.forClass(ChallengeOverlay.class);
    verify(scenario.hierarchy()).saveOverlay(saved.capture(), any());
    assertThat(saved.getValue().goldenSetVersionId()).isEqualTo(chosen);
  }

  @Test
  void actorEntryPointValidatesAndAppliesTheGoldenSet() {
    var hierarchy = mock(CalibrationHierarchyPort.class);
    UUID course = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    UUID baselineId = UUID.randomUUID();
    UUID chosen = UUID.randomUUID();
    var stored = new ChallengeOverlay(UUID.randomUUID(), course, challenge, baselineId, "READY", 1, "INHERITED");
    when(hierarchy.findOverlay(course, challenge)).thenReturn(Optional.of(stored));
    when(hierarchy.isPublishedCourseGoldenSet(course, chosen)).thenReturn(true);
    when(hierarchy.saveOverlay(any(), any())).thenAnswer(invocation -> invocation.getArgument(0));

    var result = service(hierarchy).update(course, challenge,
        new ChallengeCalibrationDraft(List.of(), List.of(), chosen), ACTOR);

    assertThat(result.goldenSetVersionId()).isEqualTo(chosen);
    assertThat(result.goldenSetMode()).isEqualTo("REPLACED");
  }

  @Test
  void actorEntryPointInheritsTheBaselineGoldenSetOnCreate() {
    var hierarchy = mock(CalibrationHierarchyPort.class);
    UUID course = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    UUID run = UUID.randomUUID();
    UUID baselineSet = UUID.randomUUID();
    when(hierarchy.findBaseline(course, run)).thenReturn(Optional.of(
        new CourseBaseline(UUID.randomUUID(), course, run, UUID.randomUUID(), baselineSet, "hash")));
    when(hierarchy.saveOverlay(any(), any())).thenAnswer(invocation -> invocation.getArgument(0));

    var created = service(hierarchy).create(course, challenge,
        run, ACTOR);

    assertThat(created.goldenSetVersionId()).isEqualTo(baselineSet);
  }

  @Test
  void rejectsNegativeDimensionWeightsBeforePersistence() {
    var hierarchy = mock(CalibrationHierarchyPort.class);
    var request = new ChallengeCalibrationDraft(List.of(),
        List.of(new ChallengeCalibrationDraft.DimensionOverride("AUTONOMY", java.math.BigDecimal.ONE.negate())), null);
    assertThatThrownBy(() -> service(hierarchy).update(UUID.randomUUID(), UUID.randomUUID(), request, ACTOR))
        .satisfies(error -> assertCoded(error, "CALIBRATION_OVERLAY_WEIGHT_INVALID", HttpStatus.UNPROCESSABLE_ENTITY));
    verify(hierarchy, never()).saveOverlay(any(), any());
  }

  @Test
  void rejectsAMissingDraftBeforePersistence() {
    var hierarchy = mock(CalibrationHierarchyPort.class);
    assertThatThrownBy(() -> service(hierarchy).update(UUID.randomUUID(), UUID.randomUUID(), null, ACTOR))
        .satisfies(error -> assertCoded(
            error, "CALIBRATION_OVERLAY_INVALID", HttpStatus.UNPROCESSABLE_ENTITY));
    verify(hierarchy, never()).saveOverlay(any(), any());
  }

  @Test
  void rejectsUnsupportedSkillActionsBeforePersistence() {
    var hierarchy = mock(CalibrationHierarchyPort.class);
    var request = new ChallengeCalibrationDraft(
        List.of(new ChallengeCalibrationDraft.SkillOverlayEntry(UUID.randomUUID(), "EXECUTE", null)), null, null);
    assertThatThrownBy(() -> service(hierarchy).update(UUID.randomUUID(), UUID.randomUUID(), request, ACTOR))
        .satisfies(error -> assertCoded(error, "CALIBRATION_OVERLAY_SKILL_INVALID", HttpStatus.UNPROCESSABLE_ENTITY));
    verify(hierarchy, never()).saveOverlay(any(), any());
  }

  @Test
  void returnsExistingOverlayInsteadOfCreatingAnotherRevisionOne() {
    var hierarchy = mock(CalibrationHierarchyPort.class);
    UUID course = UUID.randomUUID();
    UUID challenge = UUID.randomUUID();
    UUID baseline = UUID.randomUUID();
    var existing = new ChallengeOverlay(UUID.randomUUID(), course, challenge, baseline,
        "REVIEW_REQUIRED", 1, "INHERITED");
    when(hierarchy.findOverlay(course, challenge)).thenReturn(Optional.of(existing));

    var result = service(hierarchy).create(course, challenge,
        UUID.randomUUID(), ACTOR);

    assertThat(result).isSameAs(existing);
    verify(hierarchy, never()).saveOverlay(any(), any());
  }

  @Test
  void rejectsUnknownSkillVersion() {
    var hierarchy = mock(CalibrationHierarchyPort.class);
    var skills = mock(SkillVersionPort.class);
    UUID missing = UUID.randomUUID();
    var request = new ChallengeCalibrationDraft(
        List.of(new ChallengeCalibrationDraft.SkillOverlayEntry(missing, "ADD", null)), null, null);

    assertThatThrownBy(() -> new ChallengeCalibrationService(hierarchy, skills)
        .update(UUID.randomUUID(), UUID.randomUUID(), request, ACTOR))
        .satisfies(error -> assertCoded(error, "CALIBRATION_OVERLAY_SKILL_INVALID", HttpStatus.UNPROCESSABLE_ENTITY));
    verify(hierarchy, never()).saveOverlay(any(), any());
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
