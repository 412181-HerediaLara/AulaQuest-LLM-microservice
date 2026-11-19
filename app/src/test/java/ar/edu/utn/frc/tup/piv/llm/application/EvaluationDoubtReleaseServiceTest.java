package ar.edu.utn.frc.tup.piv.llm.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CorrectionOrigin;
import ar.edu.utn.frc.tup.piv.llm.application.model.CorrectionOutcome;
import ar.edu.utn.frc.tup.piv.llm.application.model.EvaluationCorrection;
import ar.edu.utn.frc.tup.piv.llm.application.model.PublishedEvaluationForRelease;
import ar.edu.utn.frc.tup.piv.llm.application.model.ScoreSnapshot;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluationDoubtPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PublishedEvaluationQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ScoreCalculated;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationGate;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationDoubtReleaseService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricKind;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.EvaluationDoubt;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.EvaluationDoubtState;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaEventProducer;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** R3: la liberación publica una sola vez la nota final y solo la publica quien resolvió la duda. */
class EvaluationDoubtReleaseServiceTest {
  private static final Instant NOW = Instant.parse("2026-11-18T12:00:00Z");

  private final EvaluationDoubtPort doubts = mock(EvaluationDoubtPort.class);
  private final PublishedEvaluationQueryPort published = mock(PublishedEvaluationQueryPort.class);
  private final KafkaEventProducer events = mock(KafkaEventProducer.class);
  private final CalibrationGate gate = mock(CalibrationGate.class);
  private final EvaluationDoubtReleaseService service = new EvaluationDoubtReleaseService(
      doubts, published, events, new OrganizationScopeContext(), gate, Clock.fixed(NOW, ZoneOffset.UTC));
  private final UUID organization = UUID.randomUUID();
  private final UUID course = UUID.randomUUID();
  private final UUID learner = UUID.randomUUID();
  private final UUID rubric = UUID.randomUUID();
  private final EvaluationDoubt doubt = EvaluationDoubt.underReview(
      new EvaluationDoubt.Identity(UUID.randomUUID(), UUID.randomUUID()),
      new EvaluationDoubt.Scope(organization, course, null, null),
      new EvaluationDoubt.Evidence(
          List.of(
              new EvaluationDoubt.Repetition(40, Map.of("clarity", 30)),
              new EvaluationDoubt.Repetition(80, Map.of("clarity", 85))),
          List.of("clarity")),
      new EvaluationDoubt.Timing(NOW.minusSeconds(72_000), NOW.minusSeconds(1)));

  private void stored() {
    when(published.findForRelease(doubt.attemptId())).thenReturn(Optional.of(
        new PublishedEvaluationForRelease(
            learner,
            new PublishedEvaluationForRelease.Rubric(rubric, "MODULAR_CUSTOM", "opencode", "deepseek"),
            72,
            List.of(
                new PublishedEvaluationForRelease.Dimension("clarity", new BigDecimal("60"), 80),
                new PublishedEvaluationForRelease.Dimension("efficiency", new BigDecimal("40"), 60)),
            Map.of("clarity", "Se entiende", "efficiency", "Falta medir"))));
    when(doubts.resolve(eq(doubt), any(), any())).thenAnswer(call -> Optional.of(doubt));
  }

  private ScoreCalculated published() {
    var payload = ArgumentCaptor.forClass(Object.class);
    verify(events).enqueueForCourse(
        eq(KafkaTopics.LLM_EVENTS), eq(doubt.attemptId().toString()), eq("SCORE_CALCULATED"),
        payload.capture(), eq(course));
    return (ScoreCalculated) payload.getValue();
  }

  @Test
  void aDoubtResolvedByAnotherTransactionBeforeTheLockIsNotReleasedNorPublishedAgain() {
    stored();
    when(doubts.lockDueByAttempt(doubt.attemptId(), NOW)).thenReturn(Optional.of(doubt));
    when(doubts.resolve(eq(doubt), any(), any())).thenReturn(Optional.empty());

    assertThat(service.releaseDue(doubt.attemptId())).isFalse();

    verify(events, never()).enqueueForCourse(any(), any(), any(), any(), any());
  }

  @Test
  void aDoubtWithoutItsPublishedEvaluationFailsSoThatItsTransactionRollsBack() {
    when(doubts.lockDueByAttempt(doubt.attemptId(), NOW)).thenReturn(Optional.of(doubt));
    when(doubts.resolve(eq(doubt), any(), any())).thenReturn(Optional.of(doubt));
    when(published.findForRelease(doubt.attemptId())).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.releaseDue(doubt.attemptId())).isInstanceOf(IllegalStateException.class);
  }

  @Test
  void theDueAttemptsAreListedFromTheClockSkippingTheExcludedOnes() {
    var excluded = List.of(UUID.randomUUID());
    var listed = List.of(UUID.randomUUID());
    when(doubts.dueAttemptIds(NOW, excluded, 7)).thenReturn(listed);
    when(doubts.countDueBefore(NOW)).thenReturn(3L);

    assertThat(service.dueAttempts(excluded, 7)).isEqualTo(listed);
    assertThat(service.overdueCount(NOW)).isEqualTo(3L);
  }

  @Test
  void withNothingDueThereIsNothingToRelease() {
    UUID attempt = UUID.randomUUID();
    when(doubts.lockDueByAttempt(attempt, NOW)).thenReturn(Optional.empty());

    assertThat(service.releaseDue(attempt)).isFalse();

    verify(events, never()).enqueueForCourse(any(), any(), any(), any(), any());
  }

  @Test
  void anExpiredDoubtIsReleasedWithTheAiScoreAsAutoReleased() {
    stored();
    when(doubts.lockDueByAttempt(doubt.attemptId(), NOW)).thenReturn(Optional.of(doubt));

    assertThat(service.releaseDue(doubt.attemptId())).isTrue();

    var resolution = ArgumentCaptor.forClass(EvaluationDoubt.Resolution.class);
    verify(doubts).resolve(eq(doubt), eq(EvaluationDoubtState.AUTO_RELEASED), resolution.capture());
    assertThat(resolution.getValue().resolvedBy()).isNull();
    assertThat(resolution.getValue().resolvedAt()).isEqualTo(NOW);
    ScoreCalculated event = published();
    assertThat(event.score()).isEqualTo(72);
    assertThat(event.dimensions()).containsExactly(Map.entry("clarity", 80), Map.entry("efficiency", 60));
    assertThat(event.justifications()).containsEntry("clarity", "Se entiende");
    assertThat(event.attemptId()).isEqualTo(doubt.attemptId());
    assertThat(event.learnerId()).isEqualTo(learner);
    assertThat(event.rubricKind()).isEqualTo(RubricKind.MODULAR_CUSTOM);
    assertThat(event.evaluator().provider()).isEqualTo("opencode");
    assertThat(event.evaluator().model()).isEqualTo("deepseek");
  }

  @Test
  void aTeacherCorrectionPublishesTheCorrectedScoreAndDimensionsInTheRubricOrder() {
    stored();
    Map<String, Integer> dimensions = new LinkedHashMap<>();
    dimensions.put("clarity", 90);
    dimensions.put("efficiency", 70);

    boolean released = service.resolveAndPublish(
        doubt, EvaluationDoubtState.CORRECTED,
        new EvaluationDoubt.Resolution(NOW, UUID.randomUUID(), UUID.randomUUID()),
        new ScoreSnapshot(82, dimensions));

    assertThat(released).isTrue();
    ScoreCalculated event = published();
    assertThat(event.score()).isEqualTo(82);
    assertThat(event.dimensions()).containsExactly(Map.entry("clarity", 90), Map.entry("efficiency", 70));
  }

  @Test
  void whoLosesTheRaceDoesNotPublishAnything() {
    when(doubts.resolve(eq(doubt), any(), any())).thenReturn(Optional.empty());

    boolean released = service.resolveAndPublish(
        doubt, EvaluationDoubtState.AUTO_RELEASED, new EvaluationDoubt.Resolution(NOW, null, null), null);

    assertThat(released).isFalse();
    verify(events, never()).enqueueForCourse(any(), any(), any(), any(), any());
  }

  @Test
  void anAttemptThatAlreadyHasItsScoreCalculatedIsNeverPublishedTwice() {
    stored();
    when(events.alreadyEnqueued("SCORE_CALCULATED", doubt.attemptId().toString())).thenReturn(true);

    assertThat(service.resolveAndPublish(
            doubt, EvaluationDoubtState.AUTO_RELEASED, new EvaluationDoubt.Resolution(NOW, null, null), null))
        .isTrue();

    verify(events, never()).enqueueForCourse(any(), any(), any(), any(), any());
  }

  @Test
  void aDoubtWhoseEvaluationVanishedFailsSoTheTransactionRollsBack() {
    when(doubts.resolve(eq(doubt), any(), any())).thenReturn(Optional.of(doubt));
    when(published.findForRelease(doubt.attemptId())).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.resolveAndPublish(
            doubt, EvaluationDoubtState.AUTO_RELEASED, new EvaluationDoubt.Resolution(NOW, null, null), null))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void aBaseRubricKindFallsBackToTheInstitutionalOne() {
    when(doubts.resolve(eq(doubt), any(), any())).thenReturn(Optional.of(doubt));
    when(published.findForRelease(doubt.attemptId())).thenReturn(Optional.of(
        new PublishedEvaluationForRelease(
            learner,
            new PublishedEvaluationForRelease.Rubric(rubric, "DEFAULT_INSTITUTIONAL", "fake", "m"),
            50, List.of(new PublishedEvaluationForRelease.Dimension("clarity", new BigDecimal("100"), 50)),
            Map.of())));

    service.resolveAndPublish(
        doubt, EvaluationDoubtState.AUTO_RELEASED, new EvaluationDoubt.Resolution(NOW, null, null), null);

    ScoreCalculated event = published();
    assertThat(event.rubricKind()).isEqualTo(RubricKind.DEFAULT_INSTITUTIONAL);
    assertThat(event.justifications()).isEmpty();
  }

  private static EvaluationCorrection correction(CorrectionOutcome outcome, int score) {
    var snapshot = new ScoreSnapshot(score, new LinkedHashMap<>(Map.of("clarity", 90, "efficiency", 70)));
    return new EvaluationCorrection(
        UUID.randomUUID(),
        new EvaluationCorrection.Target(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()),
        new EvaluationCorrection.Decision(
            null, UUID.randomUUID(), CorrectionOrigin.LOW_CONFIDENCE, outcome, "motivo"),
        new ScoreSnapshot(72, new LinkedHashMap<>(Map.of("clarity", 80, "efficiency", 60))),
        snapshot,
        null);
  }

  @Test
  void aTeacherUpholdingResolvesAsConfirmedWithoutCorrectionIdAndPublishesTheAiScore() {
    stored();
    UUID teacher = UUID.randomUUID();

    assertThat(service.resolveByTeacher(doubt, teacher, correction(CorrectionOutcome.UPHELD, 72))).isTrue();

    var resolution = ArgumentCaptor.forClass(EvaluationDoubt.Resolution.class);
    verify(doubts).resolve(eq(doubt), eq(EvaluationDoubtState.CONFIRMED), resolution.capture());
    assertThat(resolution.getValue().resolvedBy()).isEqualTo(teacher);
    assertThat(resolution.getValue().correctionId()).isNull();
    assertThat(resolution.getValue().resolvedAt()).isEqualTo(NOW);
    assertThat(published().score()).isEqualTo(72);
  }

  @Test
  void aTeacherCorrectingResolvesAsCorrectedWithTheCorrectionAndPublishesItsScore() {
    stored();
    UUID teacher = UUID.randomUUID();
    var correction = correction(CorrectionOutcome.CORRECTED, 85);

    assertThat(service.resolveByTeacher(doubt, teacher, correction)).isTrue();

    var resolution = ArgumentCaptor.forClass(EvaluationDoubt.Resolution.class);
    verify(doubts).resolve(eq(doubt), eq(EvaluationDoubtState.CORRECTED), resolution.capture());
    assertThat(resolution.getValue().correctionId()).isEqualTo(correction.id());
    assertThat(published().score()).isEqualTo(85);
  }

  private void lockedDoubt(EvaluationDoubtState state) {
    var resolved = state == EvaluationDoubtState.UNDER_REVIEW
        ? doubt
        : state == EvaluationDoubtState.NOT_HELD
            ? EvaluationDoubt.notHeld(doubt.identity(), doubt.scope(), doubt.evidence(), NOW)
            : doubt.resolve(state, new EvaluationDoubt.Resolution(
                NOW, state == EvaluationDoubtState.AUTO_RELEASED ? null : UUID.randomUUID(),
                state == EvaluationDoubtState.CORRECTED ? UUID.randomUUID() : null));
    when(doubts.lockByAttempt(doubt.attemptId())).thenReturn(Optional.of(resolved));
  }

  private void assertCode(Runnable action, String code) {
    assertThatThrownBy(action::run)
        .isInstanceOfSatisfying(
            CodedException.class, e -> assertThat(e.code()).isEqualTo(code));
  }

  @Test
  void aLowConfidenceCorrectionOnAHeldGradeGetsTheOpenDoubtToResolve() {
    lockedDoubt(EvaluationDoubtState.UNDER_REVIEW);

    assertThat(service.lockForCorrection(doubt.attemptId(), CorrectionOrigin.LOW_CONFIDENCE))
        .contains(doubt);
  }

  @Test
  void otherOriginsCannotTouchAGradeThatIsStillHeld() {
    lockedDoubt(EvaluationDoubtState.UNDER_REVIEW);

    for (var origin : List.of(CorrectionOrigin.APPEAL, CorrectionOrigin.AUDIT_SAMPLE)) {
      assertCode(() -> service.lockForCorrection(doubt.attemptId(), origin), CatalogCodes.LLM_GRADE_UNDER_REVIEW);
    }
  }

  @Test
  void aLowConfidenceCorrectionOnAReleasedDoubtIsTheAlreadyReleasedConflict() {
    for (var state : List.of(
        EvaluationDoubtState.CONFIRMED, EvaluationDoubtState.CORRECTED, EvaluationDoubtState.AUTO_RELEASED)) {
      lockedDoubt(state);

      assertCode(
          () -> service.lockForCorrection(doubt.attemptId(), CorrectionOrigin.LOW_CONFIDENCE),
          CatalogCodes.LLM_DOUBT_ALREADY_RELEASED);
    }
  }

  @Test
  void aNotHeldDoubtOrNoDoubtLeavesTheOrdinaryCorrectionFlow() {
    lockedDoubt(EvaluationDoubtState.NOT_HELD);
    assertThat(service.lockForCorrection(doubt.attemptId(), CorrectionOrigin.LOW_CONFIDENCE)).isEmpty();

    when(doubts.lockByAttempt(doubt.attemptId())).thenReturn(Optional.empty());
    assertThat(service.lockForCorrection(doubt.attemptId(), CorrectionOrigin.APPEAL)).isEmpty();
  }

  private void storedWithoutCalibration() {
    when(published.findForRelease(doubt.attemptId())).thenReturn(Optional.of(
        new PublishedEvaluationForRelease(
            learner,
            new PublishedEvaluationForRelease.Rubric(rubric, "MODULAR_CUSTOM", "opencode", "deepseek"),
            50, List.of(new PublishedEvaluationForRelease.Dimension("clarity", new BigDecimal("100"), 50)),
            Map.of(), true)));
    when(doubts.resolve(eq(doubt), any(), any())).thenAnswer(call -> Optional.of(doubt));
  }

  @Test
  void aReleasedNoteWithoutCalibrationUnderAnActiveGateTravelsAsUncalibrated() {
    when(gate.enabled()).thenReturn(true);
    storedWithoutCalibration();

    service.resolveAndPublish(
        doubt, EvaluationDoubtState.AUTO_RELEASED, new EvaluationDoubt.Resolution(NOW, null, null), null);

    assertThat(published().uncalibrated()).isTrue();
  }

  @Test
  void aReleasedNoteWithoutCalibrationIsNotMarkedWhenTheGateIsOff() {
    when(gate.enabled()).thenReturn(false);
    storedWithoutCalibration();

    service.resolveAndPublish(
        doubt, EvaluationDoubtState.AUTO_RELEASED, new EvaluationDoubt.Resolution(NOW, null, null), null);

    assertThat(published().uncalibrated()).isFalse();
  }

  @Test
  void aReleasedNoteBackedByACalibrationIsNeverMarked() {
    when(gate.enabled()).thenReturn(true);
    stored();

    service.resolveAndPublish(
        doubt, EvaluationDoubtState.AUTO_RELEASED, new EvaluationDoubt.Resolution(NOW, null, null), null);

    assertThat(published().uncalibrated()).isFalse();
  }
}
