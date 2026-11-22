package ar.edu.utn.frc.tup.piv.llm.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CorrectionCommand;
import ar.edu.utn.frc.tup.piv.llm.application.model.CorrectionOrigin;
import ar.edu.utn.frc.tup.piv.llm.application.model.CorrectionOutcome;
import ar.edu.utn.frc.tup.piv.llm.application.model.EvaluationAppeal;
import ar.edu.utn.frc.tup.piv.llm.application.model.EvaluationCorrection;
import ar.edu.utn.frc.tup.piv.llm.application.model.PublishedEvaluationForCorrection;
import ar.edu.utn.frc.tup.piv.llm.application.model.ScoreCorrectedEvent;
import ar.edu.utn.frc.tup.piv.llm.application.model.ScoreSnapshot;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluationAppealPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluationCorrectionPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PublishedEvaluationQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationCorrectionService;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationDoubtReleaseService;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaEventProducer;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;

class EvaluationCorrectionServiceTest {
  private final PublishedEvaluationQueryPort published = mock(PublishedEvaluationQueryPort.class);
  private final EvaluationAppealPort appeals = mock(EvaluationAppealPort.class);
  private final EvaluationCorrectionPort corrections = mock(EvaluationCorrectionPort.class);
  private final KafkaEventProducer events = mock(KafkaEventProducer.class);
  private final EvaluationDoubtReleaseService releases = mock(EvaluationDoubtReleaseService.class);
  private final UUID course = UUID.randomUUID();
  private final UUID attempt = UUID.randomUUID();
  private final UUID learner = UUID.randomUUID();
  private final UUID teacher = UUID.randomUUID();
  private final UUID evaluationId = UUID.randomUUID();
  private final UUID rubric = UUID.randomUUID();

  private EvaluationCorrectionService service(boolean eventEnabled) {
    var evaluation =
        new PublishedEvaluationForCorrection(
            evaluationId,
            learner,
            course,
            rubric,
            70,
            List.of(
                new PublishedEvaluationForCorrection.DimensionScore("clarity", 1, 80),
                new PublishedEvaluationForCorrection.DimensionScore("efficiency", 2, 55)));
    when(published.findPublishedForCorrection(attempt)).thenReturn(Optional.of(evaluation));
    when(corrections.insert(any())).thenAnswer(call -> Optional.of(call.getArgument(0)));
    return new EvaluationCorrectionService(
        published, appeals, corrections, events, releases, eventEnabled);
  }

  private static CorrectionCommand corrected(CorrectionOrigin origin, int score, int clarity, int efficiency) {
    return new CorrectionCommand(
        origin,
        CorrectionOutcome.CORRECTED,
        new CorrectionCommand.Proposed(score, dimensions(clarity, efficiency)),
        "  Revisé la conversación  ");
  }

  private static Map<String, Integer> dimensions(int clarity, int efficiency) {
    Map<String, Integer> map = new LinkedHashMap<>();
    map.put("clarity", clarity);
    map.put("efficiency", efficiency);
    return map;
  }

  private static void assertStatus(Runnable action, HttpStatus expected) {
    assertThatThrownBy(action::run)
        .isInstanceOfSatisfying(
            CodedException.class,
            e -> assertThat(LlmErrorCode.statusOf(e)).isEqualTo(expected));
  }

  @Test
  void aFirstCorrectionChainsFromTheOriginalAndTrimsTheReason() {
    var service = service(false);

    var saved = service.correct(course, attempt, teacher, corrected(CorrectionOrigin.AUDIT_SAMPLE, 90, 95, 80));

    assertThat(saved.previous()).isEqualTo(new ScoreSnapshot(70, dimensions(80, 55)));
    assertThat(saved.next()).isEqualTo(new ScoreSnapshot(90, dimensions(95, 80)));
    assertThat(saved.decision().reason()).isEqualTo("Revisé la conversación");
    assertThat(saved.decision().teacherId()).isEqualTo(teacher);
    assertThat(saved.decision().appealId()).isNull();
    assertThat(saved.target().learnerId()).isEqualTo(learner);
    var order = inOrder(corrections);
    order.verify(corrections).lock(evaluationId);
    order.verify(corrections).findLatest(evaluationId);
    order.verify(corrections).insert(any());
  }

  @Test
  void aNewCorrectionStartsFromTheLatestOneNotFromTheOriginal() {
    var service = service(false);
    var latest = new EvaluationCorrection(
        UUID.randomUUID(),
        new EvaluationCorrection.Target(evaluationId, attempt, course, learner),
        new EvaluationCorrection.Decision(
            null, teacher, CorrectionOrigin.LOW_CONFIDENCE, CorrectionOutcome.CORRECTED, "antes"),
        new ScoreSnapshot(70, dimensions(80, 55)),
        new ScoreSnapshot(85, dimensions(90, 78)),
        Instant.now());
    when(corrections.findLatest(evaluationId)).thenReturn(Optional.of(latest));

    var saved = service.correct(course, attempt, teacher, corrected(CorrectionOrigin.AUDIT_SAMPLE, 60, 50, 70));

    assertThat(saved.previous()).isEqualTo(latest.next());
  }

  @Test
  void anAppealCorrectionResolvesTheAppealOfTheEvaluation() {
    var service = service(false);
    UUID appealId = UUID.randomUUID();
    when(appeals.findByEvaluation(evaluationId)).thenReturn(Optional.of(
        new EvaluationAppeal(appealId, evaluationId,
            new EvaluationAppeal.Owner(attempt, course, learner), "no", Instant.now())));

    var saved = service.correct(course, attempt, teacher, corrected(CorrectionOrigin.APPEAL, 90, 95, 80));

    assertThat(saved.decision().appealId()).isEqualTo(appealId);
  }

  @Test
  void anAppealCorrectionWithoutAnAppealIsA409AndNothingIsSaved() {
    var service = service(false);
    when(appeals.findByEvaluation(evaluationId)).thenReturn(Optional.empty());

    assertStatus(
        () -> service.correct(course, attempt, teacher, corrected(CorrectionOrigin.APPEAL, 90, 95, 80)),
        HttpStatus.CONFLICT);
    verify(corrections, never()).insert(any());
  }

  @Test
  void anAlreadyResolvedAppealIsA409AndPublishesNothing() {
    var service = service(true);
    when(appeals.findByEvaluation(evaluationId)).thenReturn(Optional.of(
        new EvaluationAppeal(UUID.randomUUID(), evaluationId,
            new EvaluationAppeal.Owner(attempt, course, learner), "no", Instant.now())));
    org.mockito.Mockito.doReturn(Optional.empty()).when(corrections).insert(any());

    assertStatus(
        () -> service.correct(course, attempt, teacher, corrected(CorrectionOrigin.APPEAL, 90, 95, 80)),
        HttpStatus.CONFLICT);
    verifyNoInteractions(events);
  }

  @Test
  void upholdingKeepsTheCurrentScoreAndNeverPublishes() {
    var service = service(true);
    var command = new CorrectionCommand(
        CorrectionOrigin.AUDIT_SAMPLE, CorrectionOutcome.UPHELD, null, "Está bien");

    var saved = service.correct(course, attempt, teacher, command);

    assertThat(saved.next()).isEqualTo(saved.previous());
    verifyNoInteractions(events);
  }

  @Test
  void aCorrectionIsPublishedWithoutTheReasonWhenTheEventIsEnabled() {
    var service = service(true);
    UUID appealId = UUID.randomUUID();
    when(appeals.findByEvaluation(evaluationId)).thenReturn(Optional.of(
        new EvaluationAppeal(appealId, evaluationId,
            new EvaluationAppeal.Owner(attempt, course, learner), "no", Instant.now())));

    var saved = service.correct(course, attempt, teacher, corrected(CorrectionOrigin.APPEAL, 90, 95, 80));
    verify(appeals).findByEvaluation(evaluationId);
    var payload = ArgumentCaptor.forClass(Object.class);
    verify(events).enqueueForCourse(
        eq(KafkaTopics.LLM_EVENTS), eq(attempt.toString()), eq("SCORE_CORRECTED"), payload.capture(), any());

    var event = (ScoreCorrectedEvent) payload.getValue();
    assertThat(event.identity().learnerId()).isEqualTo(learner);
    assertThat(event.details().correctionId()).isEqualTo(saved.id());
    assertThat(event.details().rubricVersionId()).isEqualTo(rubric);
    assertThat(event.details().previousScore()).isEqualTo(70);
    assertThat(event.details().score()).isEqualTo(90);
    assertThat(event.details().dimensions()).isEqualTo(dimensions(95, 80));
    assertThat(event.details().origin()).isEqualTo("APPEAL");
    assertThat(event.toString()).doesNotContain("Revisé");
  }

  @Test
  void withTheEventDisabledTheCorrectionIsSavedButNothingIsEnqueued() {
    var service = service(false);

    service.correct(course, attempt, teacher, corrected(CorrectionOrigin.AUDIT_SAMPLE, 90, 95, 80));

    verifyNoInteractions(events);
  }

  @Test
  void invalidRequestsAreA400BeforeAnyLookup() {
    var service = service(false);
    var proposed = new CorrectionCommand.Proposed(90, dimensions(95, 80));
    CorrectionCommand[] invalid = {
      null,
      new CorrectionCommand(null, CorrectionOutcome.CORRECTED, proposed, "m"),
      new CorrectionCommand(CorrectionOrigin.APPEAL, null, proposed, "m"),
      new CorrectionCommand(CorrectionOrigin.APPEAL, CorrectionOutcome.CORRECTED, proposed, null),
      new CorrectionCommand(CorrectionOrigin.APPEAL, CorrectionOutcome.CORRECTED, proposed, "   "),
      new CorrectionCommand(CorrectionOrigin.APPEAL, CorrectionOutcome.CORRECTED, proposed, "x".repeat(2001)),
      new CorrectionCommand(CorrectionOrigin.APPEAL, CorrectionOutcome.CORRECTED, null, "m"),
      new CorrectionCommand(CorrectionOrigin.APPEAL, CorrectionOutcome.CORRECTED,
          new CorrectionCommand.Proposed(null, dimensions(95, 80)), "m"),
      new CorrectionCommand(CorrectionOrigin.APPEAL, CorrectionOutcome.CORRECTED,
          new CorrectionCommand.Proposed(90, null), "m"),
      new CorrectionCommand(CorrectionOrigin.APPEAL, CorrectionOutcome.UPHELD, proposed, "m"),
    };

    for (CorrectionCommand command : invalid) {
      assertStatus(() -> service.correct(course, attempt, teacher, command), HttpStatus.BAD_REQUEST);
    }
    verify(corrections, never()).lock(any());
    verify(corrections, never()).insert(any());
  }

  @Test
  void scoresOutOfRangeUnknownOrMissingDimensionsAndNoOpsAreA400() {
    var service = service(false);
    Map<String, Integer> unknown = dimensions(95, 80);
    unknown.put("style", 50);
    Map<String, Integer> missing = new LinkedHashMap<>();
    missing.put("clarity", 95);
    Map<String, Integer> nullValue = dimensions(95, 80);
    nullValue.put("efficiency", null);
    var origin = CorrectionOrigin.AUDIT_SAMPLE;
    var outcome = CorrectionOutcome.CORRECTED;
    CorrectionCommand[] invalid = {
      corrected(origin, 101, 95, 80),
      corrected(origin, -1, 95, 80),
      corrected(origin, 90, 101, 80),
      corrected(origin, 90, 95, -1),
      new CorrectionCommand(origin, outcome, new CorrectionCommand.Proposed(90, unknown), "m"),
      new CorrectionCommand(origin, outcome, new CorrectionCommand.Proposed(90, missing), "m"),
      new CorrectionCommand(origin, outcome, new CorrectionCommand.Proposed(90, nullValue), "m"),
      corrected(origin, 70, 80, 55),
    };

    for (CorrectionCommand command : invalid) {
      assertStatus(() -> service.correct(course, attempt, teacher, command), HttpStatus.BAD_REQUEST);
    }
    verify(corrections, never()).insert(any());
  }

  @Test
  void anAttemptOfAnotherCourseOrAMissingOneIsTheSame404() {
    var service = service(false);
    UUID otherCourse = UUID.randomUUID();
    var command = corrected(CorrectionOrigin.AUDIT_SAMPLE, 90, 95, 80);

    Throwable foreign = catchStatus(() -> service.correct(otherCourse, attempt, teacher, command));
    Throwable missing = catchStatus(() -> service.correct(course, UUID.randomUUID(), teacher, command));

    assertThat(foreign).hasMessage(missing.getMessage());
    assertThat(LlmErrorCode.statusOf((CodedException) foreign)).isEqualTo(HttpStatus.NOT_FOUND);
    verify(corrections, never()).lock(any());
  }

  @Test
  void everyFailureCarriesItsCatalogCode() {
    var service = service(false);
    when(appeals.findByEvaluation(evaluationId)).thenReturn(Optional.empty());
    var appealCommand = corrected(CorrectionOrigin.APPEAL, 90, 95, 80);

    assertThat(catchStatus(() -> service.correct(course, UUID.randomUUID(), teacher, appealCommand)))
        .isInstanceOfSatisfying(
            CodedException.class, e -> assertThat(e.code()).isEqualTo("LLM_EVALUATION_NOT_FOUND"));
    assertThat(catchStatus(() -> service.correct(course, attempt, teacher, appealCommand)))
        .isInstanceOfSatisfying(
            CodedException.class,
            e -> assertThat(e.code()).isEqualTo("LLM_APPEAL_NOT_FOUND_FOR_GRADE"));
    assertThat(catchStatus(() -> service.correct(course, attempt, teacher, null)))
        .isInstanceOfSatisfying(
            CodedException.class, e -> assertThat(e.code()).isEqualTo("VALIDATION_ERROR"));
  }

  @Test
  void anAlreadyResolvedAppealCarriesItsCatalogCode() {
    var service = service(false);
    when(appeals.findByEvaluation(evaluationId)).thenReturn(Optional.of(
        new EvaluationAppeal(UUID.randomUUID(), evaluationId,
            new EvaluationAppeal.Owner(attempt, course, learner), "no", Instant.now())));
    org.mockito.Mockito.doReturn(Optional.empty()).when(corrections).insert(any());
    var command = corrected(CorrectionOrigin.APPEAL, 90, 95, 80);

    assertThat(catchStatus(() -> service.correct(course, attempt, teacher, command)))
        .isInstanceOfSatisfying(
            CodedException.class,
            e -> assertThat(e.code()).isEqualTo("LLM_APPEAL_ALREADY_RESOLVED"));
  }

  private static Throwable catchStatus(Runnable action) {
    try {
      action.run();
    } catch (CodedException e) {
      return e;
    }
    throw new AssertionError("Se esperaba un CodedException");
  }
}
