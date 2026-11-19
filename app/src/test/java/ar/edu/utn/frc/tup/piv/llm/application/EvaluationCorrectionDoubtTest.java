package ar.edu.utn.frc.tup.piv.llm.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CorrectionCommand;
import ar.edu.utn.frc.tup.piv.llm.application.model.CorrectionOrigin;
import ar.edu.utn.frc.tup.piv.llm.application.model.CorrectionOutcome;
import ar.edu.utn.frc.tup.piv.llm.application.model.PublishedEvaluationForCorrection;
import ar.edu.utn.frc.tup.piv.llm.application.model.PublishedEvaluationForCorrection.DimensionScore;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluationAppealPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluationCorrectionPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PublishedEvaluationQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationCorrectionService;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationDoubtReleaseService;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.EvaluationDoubt;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.EvaluationDoubtState;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaEventProducer;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** R3: una corrección LOW_CONFIDENCE sobre una nota retenida resuelve la duda de la IA. */
class EvaluationCorrectionDoubtTest {
  private static final Instant NOW = Instant.parse("2026-11-18T12:00:00Z");

  private final PublishedEvaluationQueryPort published = mock(PublishedEvaluationQueryPort.class);
  private final EvaluationCorrectionPort corrections = mock(EvaluationCorrectionPort.class);
  private final KafkaEventProducer events = mock(KafkaEventProducer.class);
  private final EvaluationDoubtReleaseService releases = mock(EvaluationDoubtReleaseService.class);
  private final UUID course = UUID.randomUUID();
  private final UUID attempt = UUID.randomUUID();
  private final UUID evaluationId = UUID.randomUUID();
  private final UUID teacher = UUID.randomUUID();
  private final EvaluationCorrectionService service = service();

  private EvaluationCorrectionService service() {
    var evaluation = new PublishedEvaluationForCorrection(
        evaluationId, UUID.randomUUID(), course, UUID.randomUUID(), 70,
        List.of(
            new DimensionScore("clarity", 1, 80, new BigDecimal("60")),
            new DimensionScore("efficiency", 2, 55, new BigDecimal("40"))));
    when(published.findPublishedForCorrection(attempt)).thenReturn(Optional.of(evaluation));
    when(corrections.insert(any())).thenAnswer(call -> Optional.of(call.getArgument(0)));
    return new EvaluationCorrectionService(
        published, mock(EvaluationAppealPort.class), corrections, events, releases, true);
  }

  private EvaluationDoubt doubt(EvaluationDoubtState state) {
    var open = EvaluationDoubt.underReview(
        new EvaluationDoubt.Identity(attempt, evaluationId),
        new EvaluationDoubt.Scope(UUID.randomUUID(), course, null, null),
        new EvaluationDoubt.Evidence(
            List.of(
                new EvaluationDoubt.Repetition(40, Map.of("clarity", 30)),
                new EvaluationDoubt.Repetition(80, Map.of("clarity", 85))),
            List.of("clarity")),
        new EvaluationDoubt.Timing(NOW.minusSeconds(60), NOW.plusSeconds(3600)));
    return switch (state) {
      case UNDER_REVIEW -> open;
      case CONFIRMED -> open.resolve(state, new EvaluationDoubt.Resolution(NOW, teacher, null));
      case CORRECTED -> open.resolve(state, new EvaluationDoubt.Resolution(NOW, teacher, UUID.randomUUID()));
      case AUTO_RELEASED -> open.resolve(state, new EvaluationDoubt.Resolution(NOW, null, null));
      case NOT_HELD -> EvaluationDoubt.notHeld(open.identity(), open.scope(), open.evidence(), NOW);
    };
  }

  private void heldDoubt() {
    when(releases.lockForCorrection(eq(attempt), any()))
        .thenReturn(Optional.of(doubt(EvaluationDoubtState.UNDER_REVIEW)));
    when(releases.resolveByTeacher(any(), any(), any())).thenReturn(true);
  }

  private static CorrectionCommand upheld(CorrectionOrigin origin) {
    return new CorrectionCommand(origin, CorrectionOutcome.UPHELD, null, "Se mantiene");
  }

  private static CorrectionCommand corrected(CorrectionOrigin origin, int score, int clarity, int efficiency) {
    Map<String, Integer> dimensions = new LinkedHashMap<>();
    dimensions.put("clarity", clarity);
    dimensions.put("efficiency", efficiency);
    return new CorrectionCommand(
        origin, CorrectionOutcome.CORRECTED, new CorrectionCommand.Proposed(score, dimensions), "Corregida");
  }

  private static void assertCode(Runnable action, String code) {
    assertThatThrownBy(action::run)
        .isInstanceOfSatisfying(CodedException.class, e -> assertThat(e.code()).isEqualTo(code));
  }

  @Test
  void upholdingAHeldGradeConfirmsTheDoubtAndPublishesTheAiScoreWithoutScoreCorrected() {
    heldDoubt();

    var saved = service.correct(course, attempt, teacher, upheld(CorrectionOrigin.LOW_CONFIDENCE));

    verify(releases).resolveByTeacher(any(), eq(teacher), eq(saved));
    assertThat(saved.decision().outcome()).isEqualTo(CorrectionOutcome.UPHELD);
    // El alumno nunca vio otra nota: no hay nada que "corregir" por evento.
    verifyNoInteractions(events);
  }

  @Test
  void correctingAHeldGradePublishesTheFinalScoreComputedFromTheWeightedDimensions() {
    heldDoubt();

    // 90 * 0.6 + 61 * 0.4 = 78.4 -> 78; el cliente manda 79, dentro de la tolerancia de un punto.
    var saved = service.correct(course, attempt, teacher, corrected(CorrectionOrigin.LOW_CONFIDENCE, 79, 90, 61));

    verify(releases).resolveByTeacher(any(), eq(teacher), eq(saved));
    assertThat(saved.next().score()).isEqualTo(78);
    assertThat(saved.next().dimensions()).containsEntry("clarity", 90).containsEntry("efficiency", 61);
    assertThat(saved.decision().outcome()).isEqualTo(CorrectionOutcome.CORRECTED);
    verifyNoInteractions(events);
  }

  @Test
  void aTotalThatDisagreesWithTheWeightedMeanByMoreThanAPointIsA400AndNothingIsRegistered() {
    heldDoubt();

    assertThatThrownBy(() -> service.correct(
            course, attempt, teacher, corrected(CorrectionOrigin.LOW_CONFIDENCE, 85, 90, 61)))
        .isInstanceOfSatisfying(CodedException.class,
            e -> assertThat(e.code()).isEqualTo(CatalogCodes.VALIDATION_ERROR));

    verify(corrections, never()).insert(any());
    verify(releases, never()).resolveByTeacher(any(), any(), any());
  }

  @Test
  void ifTheDeadlineAlreadyReleasedItTheTeacherGetsTheConflictAndTheCorrectionIsNotKept() {
    heldDoubt();
    when(releases.resolveByTeacher(any(), any(), any())).thenReturn(false);

    assertCode(
        () -> service.correct(course, attempt, teacher, upheld(CorrectionOrigin.LOW_CONFIDENCE)),
        CatalogCodes.LLM_DOUBT_ALREADY_RELEASED);
  }

  @Test
  void aGuardThatRejectsTheOriginStopsBeforeAnythingIsRegistered() {
    when(releases.lockForCorrection(eq(attempt), any()))
        .thenThrow(new CodedException(CatalogCodes.LLM_GRADE_UNDER_REVIEW, "retenida"));

    assertCode(
        () -> service.correct(course, attempt, teacher, upheld(CorrectionOrigin.AUDIT_SAMPLE)),
        CatalogCodes.LLM_GRADE_UNDER_REVIEW);

    verify(corrections, never()).insert(any());
    verify(releases, never()).resolveByTeacher(any(), any(), any());
  }

  @Test
  void aNotHeldDoubtOrNoDoubtFollowsTheOrdinaryCorrectionFlow() {
    when(releases.lockForCorrection(eq(attempt), any())).thenReturn(Optional.empty());

    service.correct(course, attempt, teacher, corrected(CorrectionOrigin.LOW_CONFIDENCE, 75, 90, 53));

    verify(releases, never()).resolveByTeacher(any(), any(), any());
    verify(events).enqueueForCourse(any(), eq(attempt.toString()), eq("SCORE_CORRECTED"), any(), eq(course));
  }

  @Test
  void aLowConfidenceTotalIsCheckedAgainstTheWeightsEvenWithoutADoubt() {
    when(releases.lockForCorrection(eq(attempt), any())).thenReturn(Optional.empty());

    assertThatThrownBy(() -> service.correct(
            course, attempt, teacher, corrected(CorrectionOrigin.LOW_CONFIDENCE, 50, 90, 61)))
        .isInstanceOf(CodedException.class);

    // Con otro origen el total sigue siendo el que fija el docente.
    var saved = service.correct(course, attempt, teacher, corrected(CorrectionOrigin.AUDIT_SAMPLE, 50, 90, 61));
    assertThat(saved.next().score()).isEqualTo(50);
  }
}
