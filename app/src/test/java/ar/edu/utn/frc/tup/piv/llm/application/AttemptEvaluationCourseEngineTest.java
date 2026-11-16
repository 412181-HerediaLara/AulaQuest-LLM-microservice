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
import ar.edu.utn.frc.tup.piv.llm.application.model.DeferredRetryAttempt;
import ar.edu.utn.frc.tup.piv.llm.application.model.EvaluationExplanation;
import ar.edu.utn.frc.tup.piv.llm.application.model.PublishedEvaluation;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AttemptEvaluationPublicationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibratedRubricPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseAiModePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.DeferredEvaluationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluationReviewFlagPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorIncidentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorSkillDirectivePort;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ClosedAttempt;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.EvaluationConfig;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.EvaluationOutcome;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.PromptSources;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationWorkflowService.CalibrationWorkflowStore;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseBudgetGate;
import ar.edu.utn.frc.tup.piv.llm.application.service.DeferredEvaluationScopeNotifier;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationAvailabilityService;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationEngineSelector;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationMetrics;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationOutcomeRecorder;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluatorSkillDirectives;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.NoAiConfirmation;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.DimensionCustomInput;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.EvaluationEngine;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaEventProducer;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** El modo de IA del curso elige el motor. Un curso sin IA no recibe respuesta
 * del evaluador (ni nota, ni evento, ni cola); sin dato de Cursos espera
 * estacionado; con IA se evalúa con modelo y, si falla, se difiere. */
class AttemptEvaluationCourseEngineTest {
  private static final String RULES_PENDING = "RULES_ENGINE_PENDING";
  private static final EvaluatorSkillDirectives NO_SKILLS =
      new EvaluatorSkillDirectives(mock(EvaluatorSkillDirectivePort.class), 500, 2000);

  private final ObjectMapper mapper = new ObjectMapper();
  private final UUID rubricVersion = UUID.randomUUID();
  private final ClosedAttempt attempt =
      new ClosedAttempt(
          UUID.randomUUID(),
          UUID.randomUUID(),
          UUID.randomUUID(),
          UUID.randomUUID(),
          mapper
              .createArrayNode()
              .add(mapper.createObjectNode().put("role", "student").put("content", "no entiendo"))
              .add(mapper.createObjectNode().put("role", "tutor").put("content", "¿Qué probaste?")));

  private final CourseAiModePort modes = mock(CourseAiModePort.class);
  private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
  private final EvaluationMetrics metrics = new EvaluationMetrics(registry);
  private final ModelInvocationService models = mock(ModelInvocationService.class);
  private final RubricVersionRepository rubrics = mock(RubricVersionRepository.class);
  private final AttemptEvaluationPublicationPort published =
      mock(AttemptEvaluationPublicationPort.class);
  private final KafkaEventProducer events = mock(KafkaEventProducer.class);
  private final DeferredEvaluationPort queue = mock(DeferredEvaluationPort.class);
  private final EvaluatorIncidentPort incidents = mock(EvaluatorIncidentPort.class);
  private final EvaluationReviewFlagPort reviewFlags = mock(EvaluationReviewFlagPort.class);
  private final EvaluationAvailabilityService availability =
      new EvaluationAvailabilityService(
          mock(CalibrationWorkflowStore.class),
          false,
          CourseBudgetGate.disabled(),
          new EvaluationEngineSelector(modes),
          // Sin tiempo mínimo: alcanza con dos lecturas sin IA seguidas para cerrar.
          new NoAiConfirmation(Duration.ZERO, Clock.systemUTC()));
  private final EvaluationOutcomeRecorder recorder =
      new EvaluationOutcomeRecorder(events, queue, incidents, metrics, reviewFlags, availability);
  private final AttemptEvaluationService service =
      new AttemptEvaluationService(
          new PromptSources(rubrics, NO_SKILLS, mock(CalibratedRubricPort.class)),
          models,
          published,
          mapper,
          new EvaluationConfig(
              rubricVersion, Duration.ofSeconds(1), Duration.ofMinutes(30), 40),
          recorder);

  @BeforeEach
  void aRubricWithTwoDimensions() {
    when(rubrics.effectiveDimensions(rubricVersion))
        .thenReturn(
            List.of(
                new DimensionCustomInput("autonomy", "Autonomía", "a", null, BigDecimal.valueOf(60)),
                new DimensionCustomInput("clarity", "Claridad", "b", null, BigDecimal.valueOf(40))));
    when(published.publish(any(PublishedEvaluation.class), any(EvaluationExplanation.class)))
        .thenReturn(Optional.of(UUID.randomUUID()));
  }

  private void modelAnswers() {
    ObjectNode node = mapper.createObjectNode().put("autonomy", 90).put("clarity", 70);
    node.set(
        "justification",
        node.objectNode().put("autonomy", "Probó antes de pedir").put("clarity", "Preguntas claras"));
    node.put("confidence", 0.8);
    when(models.invoke(eq(ModelFunction.EVALUATOR), anyString(), anyString(), any(), any()))
        .thenReturn(new ModelInvocationResult(node.toString(), "fake", "fake-evaluator-v1"));
  }

  private double engineCount(String mode, String engine) {
    var counter =
        registry
            .find(EvaluationMetrics.ENGINE_COUNTER)
            .tag("mode", mode)
            .tag("engine", engine)
            .counter();
    return counter == null ? 0 : counter.count();
  }

  private void verifyNoAnswerAtAll() {
    verify(models, never()).invoke(any(), any(), any(), any(), any());
    verify(events, never()).enqueue(any(), anyString(), anyString(), any());
    verify(events, never()).enqueueForCourse(any(), anyString(), anyString(), any(), any());
    verify(incidents, never()).openIncidentIfNone(any(), any());
    verify(queue, never()).enqueue(any(), any(), any());
    verify(queue, never()).park(any(), any());
    verify(published, never()).publish(any(), any());
    verify(reviewFlags, never()).flag(any(), any(), any());
  }

  @Test
  void aCourseWithoutAiGetsNoAnswerFromTheEvaluator() {
    when(modes.modeOf(attempt.courseCohortId())).thenReturn(CourseAiMode.NO_AI);

    EvaluationOutcome outcome = service.evaluate(attempt);

    assertThat(outcome).isEqualTo(EvaluationOutcome.SKIPPED_NO_AI);
    verifyNoAnswerAtAll();
    // Cierra la fila del claim, si la había, y con ella purga la transcripción (D3).
    verify(queue).markCompleted(attempt.attemptId());
    assertThat(engineCount("no_ai", "none")).isEqualTo(1);
    assertThat(engineCount("no_ai", "rules")).isZero();
  }

  @Test
  void aCourseWithoutAiAndWithoutEvidencePublishesNoScoreNotEvaluatedEither() {
    when(modes.modeOf(attempt.courseCohortId())).thenReturn(CourseAiMode.NO_AI);
    var empty =
        new ClosedAttempt(
            attempt.attemptId(),
            attempt.courseCohortId(),
            attempt.learnerId(),
            attempt.challengeId(),
            mapper.createArrayNode());

    assertThat(service.evaluate(empty)).isEqualTo(EvaluationOutcome.SKIPPED_NO_AI);
    verifyNoAnswerAtAll();
  }

  @Test
  void aRetryOfACourseThatTurnedWithoutAiClosesItsRowWithoutAnswering() {
    when(modes.modeOf(attempt.courseCohortId())).thenReturn(CourseAiMode.NO_AI);

    EvaluationOutcome outcome = service.retry(attempt);

    assertThat(outcome).isEqualTo(EvaluationOutcome.SKIPPED_NO_AI);
    verifyNoAnswerAtAll();
    verify(queue).markCompleted(attempt.attemptId());
  }

  @Test
  void aRetryWithoutDataFromCoursesParksItAgainWithoutCallingTheModel() {
    when(modes.modeOf(attempt.courseCohortId())).thenReturn(CourseAiMode.UNKNOWN);

    EvaluationOutcome outcome = service.retry(attempt);

    assertThat(outcome).isEqualTo(EvaluationOutcome.RULES_PENDING);
    verify(queue).park(any(), eq(RULES_PENDING));
    verify(models, never()).invoke(any(), any(), any(), any(), any());
  }

  @Test
  void aCourseWithAiIsScoredByTheModelAsBefore() {
    when(modes.modeOf(attempt.courseCohortId())).thenReturn(CourseAiMode.AI_ENABLED);
    modelAnswers();

    EvaluationOutcome outcome = service.evaluate(attempt);

    assertThat(outcome).isEqualTo(EvaluationOutcome.COMPLETED);
    verify(events)
        .enqueueForCourse(eq(KafkaTopics.LLM_EVENTS), anyString(), eq("SCORE_CALCULATED"), any(), any());
    verify(queue, never()).park(any(), any());
    assertThat(engineCount("ai_enabled", "model")).isEqualTo(1);
  }

  @Test
  void withoutDataFromCoursesTheAttemptWaitsParkedSoNoScoreIsLost() {
    when(modes.modeOf(attempt.courseCohortId())).thenReturn(CourseAiMode.UNKNOWN);

    assertThat(service.evaluate(attempt)).isEqualTo(EvaluationOutcome.RULES_PENDING);
    verify(models, never()).invoke(any(), any(), any(), any(), any());
    var parked = ArgumentCaptor.forClass(DeferredRetryAttempt.class);
    verify(queue).park(parked.capture(), eq(RULES_PENDING));
    assertThat(parked.getValue().attemptId()).isEqualTo(attempt.attemptId());
    assertThat(parked.getValue().transcript()).isEqualTo(attempt.transcript());
    verify(events, never()).enqueue(any(), anyString(), anyString(), any());
    verify(incidents, never()).openIncidentIfNone(any(), any());
    verify(queue, never()).markCompleted(any());
    assertThat(engineCount("unknown", "rules")).isEqualTo(1);
  }

  @Test
  void aCourseThatTurnsAiEnabledWakesItsParkedAttempts() {
    UUID course = attempt.courseCohortId();
    when(modes.modeOf(course)).thenReturn(CourseAiMode.UNKNOWN);
    service.evaluate(attempt);
    verify(queue).park(any(), eq(RULES_PENDING));

    when(modes.modeOf(course)).thenReturn(CourseAiMode.AI_ENABLED);
    when(queue.parkedCohortsAfter(RULES_PENDING, null, 10)).thenReturn(List.of(course));
    when(queue.wakeParked(course, RULES_PENDING)).thenReturn(40);

    assertThat(recorder.resumeRulesParked(10)).isEqualTo(40);
    verify(queue).wakeParked(course, RULES_PENDING);
    verify(queue, never()).completeParked(any(), any());
    // Revisar lo estacionado no es una pasada de evaluación: no suma en la métrica.
    assertThat(engineCount("ai_enabled", "model")).isZero();
  }

  @Test
  void aCourseStillWithoutAiOnTheNextPassClosesItsParkedAttemptsWithoutPublishing() {
    UUID noAi = UUID.randomUUID();
    when(modes.modeOf(noAi)).thenReturn(CourseAiMode.NO_AI);
    when(queue.parkedCohortsAfter(RULES_PENDING, null, 10)).thenReturn(List.of(noAi));
    when(queue.completeParked(noAi, RULES_PENDING))
        .thenReturn(List.of(UUID.randomUUID(), UUID.randomUUID()));

    // Una sola lectura sin IA no purga: purgar no tiene vuelta atrás.
    assertThat(recorder.resumeRulesParked(10)).isZero();
    verify(queue, never()).completeParked(any(), any());

    assertThat(recorder.resumeRulesParked(10)).isZero();
    verify(queue).completeParked(noAi, RULES_PENDING);
    verify(queue, never()).wakeParked(any(), any());
    verify(events, never()).enqueue(any(), anyString(), anyString(), any());
    assertThat(registry.find(EvaluationMetrics.ENGINE_COUNTER).counters()).isEmpty();
  }

  @Test
  void anyOtherAnswerBetweenTwoReadingsWithoutAiStartsTheConfirmationAgain() {
    UUID flapping = UUID.randomUUID();
    when(modes.modeOf(flapping))
        .thenReturn(CourseAiMode.NO_AI, CourseAiMode.UNKNOWN, CourseAiMode.NO_AI);
    when(queue.parkedCohortsAfter(RULES_PENDING, null, 10)).thenReturn(List.of(flapping));

    recorder.resumeRulesParked(10);
    recorder.resumeRulesParked(10);
    recorder.resumeRulesParked(10);

    verify(queue, never()).completeParked(any(), any());
  }

  @Test
  void aDuplicateOfAnAttemptAlreadyScoredIsNotCountedInTheEngineMetric() {
    when(modes.modeOf(attempt.courseCohortId())).thenReturn(CourseAiMode.AI_ENABLED);
    when(published.alreadyEvaluated(attempt.attemptId())).thenReturn(true);

    assertThat(service.evaluate(attempt)).isEqualTo(EvaluationOutcome.COMPLETED);
    assertThat(registry.find(EvaluationMetrics.ENGINE_COUNTER).counters()).isEmpty();
  }

  @Test
  void aCourseStillWithoutDataKeepsItsAttemptsParked() {
    UUID unknown = UUID.randomUUID();
    when(modes.modeOf(unknown)).thenReturn(CourseAiMode.UNKNOWN);
    when(queue.parkedCohortsAfter(RULES_PENDING, null, 10)).thenReturn(List.of(unknown));

    assertThat(recorder.resumeRulesParked(10)).isZero();
    verify(queue, never()).wakeParked(any(), any());
    verify(queue, never()).completeParked(any(), any());
  }

  @Test
  void eachPassContinuesAfterTheLastCourseCheckedSoNoCourseIsLeftOut() {
    // Hay más cursos estacionados que el tope de la pasada: la siguiente sigue
    // desde el último revisado y, al terminar, vuelve a empezar.
    UUID first = UUID.randomUUID();
    UUID second = UUID.randomUUID();
    UUID third = UUID.randomUUID();
    when(modes.modeOf(any())).thenReturn(CourseAiMode.UNKNOWN);
    when(queue.parkedCohortsAfter(RULES_PENDING, null, 2)).thenReturn(List.of(first, second));
    when(queue.parkedCohortsAfter(RULES_PENDING, second, 2)).thenReturn(List.of(third));

    recorder.resumeRulesParked(2);
    recorder.resumeRulesParked(2);
    recorder.resumeRulesParked(2);

    var order = org.mockito.Mockito.inOrder(queue);
    order.verify(queue).parkedCohortsAfter(RULES_PENDING, null, 2);
    order.verify(queue).parkedCohortsAfter(RULES_PENDING, second, 2);
    order.verify(queue).parkedCohortsAfter(RULES_PENDING, null, 2);
  }

  @Test
  void aRecorderWithoutGatesEvaluatesDirectlyAndNeverParks() {
    var recorder =
        new EvaluationOutcomeRecorder(
            events, queue, incidents, metrics, mock(DeferredEvaluationScopeNotifier.class));

    assertThat(recorder.engineFor(attempt)).isEqualTo(EvaluationEngine.MODEL);
    assertThat(
            recorder.unlessCourseWaits(
                attempt, EvaluationEngine.RULES, () -> EvaluationOutcome.COMPLETED, Runnable::run))
        .isEqualTo(EvaluationOutcome.COMPLETED);
    verify(queue, never()).park(any(), any());
  }

  @Test
  void aModelFailureDefersTheAttemptAndNeverFallsBackToTheRules() {
    when(modes.modeOf(attempt.courseCohortId())).thenReturn(CourseAiMode.AI_ENABLED);
    when(models.invoke(eq(ModelFunction.EVALUATOR), anyString(), anyString(), any(), any()))
        .thenThrow(new IllegalStateException("proveedor caído"));

    EvaluationOutcome outcome = service.evaluate(attempt);

    assertThat(outcome).isEqualTo(EvaluationOutcome.DEFERRED);
    verify(queue).enqueue(any(), eq("MODEL_UNAVAILABLE"), any());
    verify(queue, never()).park(any(), eq(RULES_PENDING));
    verify(published, never()).publish(any(), any());
  }
}
