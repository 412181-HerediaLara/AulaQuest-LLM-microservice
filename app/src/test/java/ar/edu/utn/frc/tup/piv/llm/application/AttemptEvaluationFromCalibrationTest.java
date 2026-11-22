package ar.edu.utn.frc.tup.piv.llm.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RubricVersionRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.EvaluationExplanation;
import ar.edu.utn.frc.tup.piv.llm.application.model.PublishedEvaluation;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AttemptEvaluationPublicationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibratedRubricPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.DeferredEvaluationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluationReviewFlagPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorIncidentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorSkillDirectivePort;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ClosedAttempt;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.EvaluationConfig;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.EvaluationOutcome;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.PromptSources;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ScoreCalculated;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ScoreDeferred;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationAvailabilityService;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationMetrics;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationOutcomeRecorder;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluatorSkillDirectives;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.DimensionCustomInput;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricKind;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaEventProducer;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** US G03: la rúbrica del intento sale de la calibración vigente (desafío y, si
 * no hay, curso) y sin calibración se usa la institucional configurada. */
class AttemptEvaluationFromCalibrationTest {
  private static final EvaluatorSkillDirectives NO_SKILLS =
      new EvaluatorSkillDirectives(mock(EvaluatorSkillDirectivePort.class), 500, 2000);
  private final ObjectMapper mapper = new ObjectMapper();
  /** Rúbrica de la config: encendido el interruptor, solo sin calibración. */
  private final UUID configuredVersion = UUID.randomUUID();
  /** Rúbrica de 2 dimensiones de la calibración. */
  private final UUID calibratedVersion = UUID.randomUUID();
  private final ClosedAttempt attempt =
      new ClosedAttempt(
          UUID.randomUUID(),
          UUID.randomUUID(),
          UUID.randomUUID(),
          UUID.randomUUID(),
          mapper
              .createArrayNode()
              .add(mapper.createObjectNode().put("role", "student").put("content", "dudas")));

  private final RubricVersionRepository rubrics = mock(RubricVersionRepository.class);
  private final CalibratedRubricPort calibrated = mock(CalibratedRubricPort.class);
  private final ModelInvocationService models = mock(ModelInvocationService.class);
  private final KafkaEventProducer events = mock(KafkaEventProducer.class);
  private final AttemptEvaluationPublicationPort published =
      mock(AttemptEvaluationPublicationPort.class);
  private final DeferredEvaluationPort deferredQueue = mock(DeferredEvaluationPort.class);
  private final EvaluationOutcomeRecorder outcomes =
      new EvaluationOutcomeRecorder(
          events,
          deferredQueue,
          mock(EvaluatorIncidentPort.class),
          new EvaluationMetrics(null),
          mock(EvaluationReviewFlagPort.class),
          mock(EvaluationAvailabilityService.class));

  @BeforeEach
  void publishInsertsByDefault() {
    when(published.publish(any(PublishedEvaluation.class), any(EvaluationExplanation.class)))
        .thenReturn(Optional.of(UUID.randomUUID()));
    when(rubrics.rubricKindOf(calibratedVersion)).thenReturn("MODULAR_CUSTOM");
    when(rubrics.effectiveDimensions(calibratedVersion))
        .thenReturn(
            List.of(
                new DimensionCustomInput("design", "Diseño", "a", null, BigDecimal.valueOf(60)),
                new DimensionCustomInput("tests", "Testing", "b", null, BigDecimal.valueOf(40))));
  }

  private static final UUID RUN = UUID.randomUUID();

  private static CalibratedRubricPort.GoverningCalibration governing(UUID version) {
    return new CalibratedRubricPort.GoverningCalibration(version, RUN, false);
  }

  private AttemptEvaluationService service() {
    return new AttemptEvaluationService(
        new PromptSources(rubrics, NO_SKILLS, calibrated),
        models,
        published,
        mapper,
        new EvaluationConfig(
            configuredVersion, Duration.ofSeconds(1), Duration.ofMinutes(30), 40),
        outcomes);
  }

  private void modelAnswersTwoDimensions() {
    var node = mapper.createObjectNode().put("design", 90).put("tests", 80);
    ObjectNode justification = node.objectNode();
    justification.put("design", "Buen diseño del alumno").put("tests", "Pruebas razonables");
    node.set("justification", justification);
    node.put("confidence", 0.8);
    when(models.invoke(eq(ModelFunction.EVALUATOR), anyString(), anyString(), any(), any()))
        .thenReturn(new ModelInvocationResult(node.toString(), "fake", "fake-evaluator-v1"));
  }

  @Test
  void aChallengeCalibrationDefinesTheDimensionsAndTheRubricVersionOfTheEvent() {
    when(calibrated.governingOf(attempt.challengeId(), attempt.courseCohortId()))
        .thenReturn(Optional.of(governing(calibratedVersion)));
    modelAnswersTwoDimensions();

    var outcome = service().evaluate(attempt);

    assertThat(outcome).isEqualTo(EvaluationOutcome.COMPLETED);
    var payload = ArgumentCaptor.forClass(Object.class);
    verify(events)
        .enqueueForCourse(
            eq(KafkaTopics.LLM_EVENTS), anyString(), eq("SCORE_CALCULATED"), payload.capture(), any());
    var score = (ScoreCalculated) payload.getValue();
    assertThat(score.rubricVersionId()).isEqualTo(calibratedVersion);
    assertThat(score.rubricKind()).isEqualTo(RubricKind.MODULAR_CUSTOM);
    assertThat(score.dimensions()).containsOnlyKeys("design", "tests");
    assertThat(score.score()).isEqualTo(86);
    verify(rubrics, never()).weightsAndPrompts(configuredVersion);
  }

  @Test
  void aCourseOnlyCalibrationIsResolvedWithTheChallengeIdAndTheCourse() {
    var noChallenge =
        new ClosedAttempt(
            attempt.attemptId(),
            attempt.courseCohortId(),
            attempt.learnerId(),
            null,
            attempt.transcript());
    when(calibrated.governingOf(null, attempt.courseCohortId()))
        .thenReturn(Optional.of(governing(calibratedVersion)));
    modelAnswersTwoDimensions();

    var outcome = service().evaluate(noChallenge);

    assertThat(outcome).isEqualTo(EvaluationOutcome.COMPLETED);
    verify(calibrated).governingOf(null, attempt.courseCohortId());
  }

  private void configuredRubricHasTwoDimensions() {
    when(rubrics.effectiveDimensions(configuredVersion))
        .thenReturn(
            List.of(
                new DimensionCustomInput("design", "Diseño", "a", null, BigDecimal.valueOf(50)),
                new DimensionCustomInput("tests", "Testing", "b", null, BigDecimal.valueOf(50))));
  }

  private ScoreCalculated scoreCalculated() {
    var payload = ArgumentCaptor.forClass(Object.class);
    verify(events)
        .enqueueForCourse(
            eq(KafkaTopics.LLM_EVENTS), anyString(), eq("SCORE_CALCULATED"), payload.capture(), any());
    return (ScoreCalculated) payload.getValue();
  }

  @Test
  void withoutACalibrationTheConfiguredInstitutionalRubricIsUsed() {
    when(calibrated.governingOf(any(), any())).thenReturn(Optional.empty());
    configuredRubricHasTwoDimensions();
    modelAnswersTwoDimensions();

    var outcome = service().evaluate(attempt);

    assertThat(outcome).isEqualTo(EvaluationOutcome.COMPLETED);
    assertThat(scoreCalculated().rubricVersionId()).isEqualTo(configuredVersion);
    verify(events, never()).enqueueForCourse(any(), anyString(), eq("SCORE_DEFERRED"), any(ScoreDeferred.class), any());
    verify(deferredQueue, never()).enqueue(any(), anyString(), any());
  }


  @Test
  void aCalibratedTeacherRubricWithTheInstitutionalKeysIsUsed() {
    UUID teacherVersion = UUID.randomUUID();
    when(rubrics.rubricKindOf(teacherVersion)).thenReturn("DEFAULT_INSTITUTIONAL");
    when(rubrics.effectiveDimensions(teacherVersion))
        .thenReturn(
            List.of(
                new DimensionCustomInput("design", "Diseño", "a", null, BigDecimal.valueOf(60)),
                new DimensionCustomInput("tests", "Testing", "b", null, BigDecimal.valueOf(40))));
    when(calibrated.governingOf(any(), any())).thenReturn(Optional.of(governing(teacherVersion)));
    modelAnswersTwoDimensions();

    var outcome = service().evaluate(attempt);

    assertThat(outcome).isEqualTo(EvaluationOutcome.COMPLETED);
    assertThat(scoreCalculated().rubricVersionId()).isEqualTo(teacherVersion);
    verify(rubrics, never()).effectiveDimensions(configuredVersion);
  }

  @Test
  void theFirstGradedAttemptFreezesTheRunThatGovernedItsEvaluation() {
    when(calibrated.governingOf(attempt.challengeId(), attempt.courseCohortId()))
        .thenReturn(Optional.of(governing(calibratedVersion)));
    modelAnswersTwoDimensions();

    assertThat(service().evaluate(attempt)).isEqualTo(EvaluationOutcome.COMPLETED);

    verify(calibrated).freezeOnFirstGradedAttempt(
        attempt.courseCohortId(), attempt.challengeId(), attempt.attemptId(), RUN);
  }

  @Test
  void aFailureWhileFreezingDoesNotStopTheScore() {
    when(calibrated.governingOf(attempt.challengeId(), attempt.courseCohortId()))
        .thenReturn(Optional.of(governing(calibratedVersion)));
    when(calibrated.freezeOnFirstGradedAttempt(any(), any(), any(), any()))
        .thenThrow(new IllegalStateException("la base no responde"));
    modelAnswersTwoDimensions();

    assertThat(service().evaluate(attempt)).isEqualTo(EvaluationOutcome.COMPLETED);

    assertThat(scoreCalculated().rubricVersionId()).isEqualTo(calibratedVersion);
    verify(events, never()).enqueueForCourse(any(), anyString(), eq("SCORE_DEFERRED"), any(ScoreDeferred.class), any());
  }

  @Test
  void theInstitutionalRubricHasNoRunSoNothingIsFrozen() {
    when(calibrated.governingOf(any(), any())).thenReturn(Optional.empty());
    configuredRubricHasTwoDimensions();
    modelAnswersTwoDimensions();

    assertThat(service().evaluate(attempt)).isEqualTo(EvaluationOutcome.COMPLETED);

    verify(calibrated, never()).freezeOnFirstGradedAttempt(any(), any(), any(), any());
  }

  @Test
  void anAttemptWithoutChallengeIsNotFrozen() {
    var noChallenge = new ClosedAttempt(attempt.attemptId(), attempt.courseCohortId(),
        attempt.learnerId(), null, attempt.transcript());
    when(calibrated.governingOf(null, attempt.courseCohortId()))
        .thenReturn(Optional.of(governing(calibratedVersion)));
    modelAnswersTwoDimensions();

    assertThat(service().evaluate(noChallenge)).isEqualTo(EvaluationOutcome.COMPLETED);

    verify(calibrated, never()).freezeOnFirstGradedAttempt(any(), any(), any(), any());
  }

  @Test
  void anAttemptAlreadyScoredInParallelDoesNotFreeze() {
    when(published.publish(any(PublishedEvaluation.class), any(EvaluationExplanation.class)))
        .thenReturn(Optional.empty());
    when(calibrated.governingOf(attempt.challengeId(), attempt.courseCohortId()))
        .thenReturn(Optional.of(governing(calibratedVersion)));
    modelAnswersTwoDimensions();

    service().evaluate(attempt);

    verify(calibrated, never()).freezeOnFirstGradedAttempt(any(), any(), any(), any());
  }
}
