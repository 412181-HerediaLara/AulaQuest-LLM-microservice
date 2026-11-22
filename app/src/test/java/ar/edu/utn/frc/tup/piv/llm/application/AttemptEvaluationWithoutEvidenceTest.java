package ar.edu.utn.frc.tup.piv.llm.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibratedRubricPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorSkillDirectivePort;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluatorSkillDirectives;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.PromptSources;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.DeferredEvaluationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorIncidentPort;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.PublishedEvaluationRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.EvaluationExplanation;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RubricVersionRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluationReviewFlagPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AttemptEvaluationPublicationPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationAvailabilityService;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ClosedAttempt;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.EvaluationConfig;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.EvaluationOutcome;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ScoreNotEvaluated;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationMetrics;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationOutcomeRecorder;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.DimensionInput;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Dimension;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaEventProducer;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** Un intento sin evidencia evaluable cierra con `SCORE_NOT_EVALUATED`, sin
 * llamar al modelo, sin nota y una sola vez (acuerdo con Tema 05, US #4463). */
class AttemptEvaluationWithoutEvidenceTest {
  /** Sin skills: el prompt queda igual que antes de la US #7638. */
  private static final EvaluatorSkillDirectives NO_SKILLS =
      new EvaluatorSkillDirectives(mock(EvaluatorSkillDirectivePort.class), 500, 2000);
  private static final String NOT_EVALUATED = "SCORE_NOT_EVALUATED";

  private final ObjectMapper mapper = new ObjectMapper();
  private final UUID rubricVersionId = UUID.randomUUID();
  private final RubricVersionRepository rubrics = mock(RubricVersionRepository.class);
  private final ModelInvocationService models = mock(ModelInvocationService.class);
  private final KafkaEventProducer events = mock(KafkaEventProducer.class);
  private final AttemptEvaluationPublicationPort published = mock(AttemptEvaluationPublicationPort.class);
  private final DeferredEvaluationPort deferredQueue = mock(DeferredEvaluationPort.class);
  private final EvaluatorIncidentPort incidents = mock(EvaluatorIncidentPort.class);
  private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
  private final EvaluationOutcomeRecorder outcomes =
      new EvaluationOutcomeRecorder(
          events,
          deferredQueue,
          incidents,
          new EvaluationMetrics(registry),
          mock(EvaluationReviewFlagPort.class),
          mock(EvaluationAvailabilityService.class));
  private final AttemptEvaluationService service =
      new AttemptEvaluationService(
          new PromptSources(rubrics, NO_SKILLS, mock(CalibratedRubricPort.class)),
          models,
          published,
          mapper,
          new EvaluationConfig(
              rubricVersionId, Duration.ofMillis(1000), Duration.ofMinutes(30), 40),
          outcomes);

  @BeforeEach
  void appendInsertsByDefault() {
    when(published.publish(
        any(ar.edu.utn.frc.tup.piv.llm.application.model.PublishedEvaluation.class),
        any(EvaluationExplanation.class))).thenReturn(Optional.of(UUID.randomUUID()));
  }

  @Test
  void anEmptyChatClosesWithoutGradeAndNeverCallsTheModel() {
    var attempt = attemptWith(mapper.createArrayNode());

    var outcome = service.evaluate(attempt);

    assertThat(outcome).isEqualTo(EvaluationOutcome.NOT_EVALUATED);
    var event = publishedNotEvaluated(attempt);
    assertThat(event.reason()).isEqualTo("NO_CHAT");
    assertThat(event.attemptId()).isEqualTo(attempt.attemptId());
    assertThat(event.courseCohortId()).isEqualTo(attempt.courseCohortId());
    assertThat(event.learnerId()).isEqualTo(attempt.learnerId());
    verify(models, never()).invoke(any(), anyString(), anyString(), any(), any());
    verify(published, never()).publish(
        any(ar.edu.utn.frc.tup.piv.llm.application.model.PublishedEvaluation.class),
        any(EvaluationExplanation.class));
    verify(events, never()).enqueueForCourse(any(), anyString(), eq("SCORE_CALCULATED"), any(), any());
    verify(events, never()).enqueueForCourse(any(), anyString(), eq("SCORE_DEFERRED"), any(), any());
    verify(deferredQueue, never()).enqueue(any(), anyString(), any());
  }

  @Test
  void onlyQuestionsWithoutHelpCloseWithoutGradeAsNoUsableTutorResponse() {
    var attempt =
        attemptWith(
            mapper
                .createArrayNode()
                .add(turn("student", "¿cómo sigo?", "unavailable"))
                .add(turn("student", "¿alguien ahí?", "unavailable")));

    var outcome = service.evaluate(attempt);

    assertThat(outcome).isEqualTo(EvaluationOutcome.NOT_EVALUATED);
    assertThat(publishedNotEvaluated(attempt).reason()).isEqualTo("NO_USABLE_TUTOR_RESPONSE");
    verify(models, never()).invoke(any(), anyString(), anyString(), any(), any());
  }

  @Test
  void aQuestionWithoutHelpIsNotShownToTheModelButStaysInTheStoredTranscript() {
    when(rubrics.weightsAndPrompts(rubricVersionId)).thenReturn(fullRubric());
    var userPrompt = ArgumentCaptor.forClass(String.class);
    when(models.invoke(
            eq(ModelFunction.EVALUATOR), anyString(), userPrompt.capture(), any(), any()))
        .thenReturn(new ModelInvocationResult(scoresWithExplanation(), "fake", "fake-evaluator-v1"));
    var attempt =
        attemptWith(
            mapper
                .createArrayNode()
                .add(turn("student", "primera consulta", "completed"))
                .add(turn("tutor", "respuesta útil", "completed"))
                .add(turn("student", "pregunta caída", "unavailable")));

    var outcome = service.evaluate(attempt);

    assertThat(outcome).isEqualTo(EvaluationOutcome.COMPLETED);
    assertThat(userPrompt.getValue()).contains("primera consulta").doesNotContain("pregunta caída");
    var explanation = ArgumentCaptor.forClass(EvaluationExplanation.class);
    verify(published).publish(any(), explanation.capture());
    assertThat(explanation.getValue().transcriptJson()).contains("pregunta caída");
    verify(events, never()).enqueueForCourse(any(), anyString(), eq(NOT_EVALUATED), any(), any());
  }

  @Test
  void aSecondClosureOfAnAttemptThatAlreadyClosedWithoutGradePublishesNothing() {
    var attempt = attemptWith(mapper.createArrayNode());
    when(events.alreadyEnqueued(NOT_EVALUATED, attempt.attemptId().toString())).thenReturn(true);

    var outcome = service.evaluate(attempt);

    assertThat(outcome).isEqualTo(EvaluationOutcome.COMPLETED);
    verify(events, never()).enqueue(any(), anyString(), anyString(), any());
    verify(events, never()).enqueueForCourse(any(), anyString(), anyString(), any(), any());
    verify(deferredQueue).markCompleted(attempt.attemptId());
  }

  @Test
  void aChatThatArrivesAfterTheAttemptClosedWithoutGradeIsNotEvaluated() {
    var attempt =
        attemptWith(mapper.createArrayNode().add(turn("student", "hola", "completed")));
    when(events.alreadyEnqueued(NOT_EVALUATED, attempt.attemptId().toString())).thenReturn(true);

    var outcome = service.evaluate(attempt);

    assertThat(outcome).isEqualTo(EvaluationOutcome.COMPLETED);
    verify(models, never()).invoke(any(), anyString(), anyString(), any(), any());
    verify(events, never()).enqueue(any(), anyString(), anyString(), any());
    verify(events, never()).enqueueForCourse(any(), anyString(), anyString(), any(), any());
  }

  @Test
  void retryingADeferredAttemptWithoutEvidenceClosesItWithoutAnnouncingRecovery() {
    var attempt = attemptWith(mapper.createArrayNode());
    UUID incidentId = UUID.randomUUID();
    when(deferredQueue.markCompleted(attempt.attemptId())).thenReturn(Optional.of(incidentId));
    when(incidents.resolveIncident(incidentId)).thenReturn(true);

    var outcome = service.retry(attempt);

    assertThat(outcome).isEqualTo(EvaluationOutcome.NOT_EVALUATED);
    assertThat(publishedNotEvaluated(attempt).reason()).isEqualTo("NO_CHAT");
    verify(deferredQueue).markCompleted(attempt.attemptId());
    verify(events, never())
        .enqueue(
            any(), anyString(), eq(EvaluationOutcomeRecorder.EVALUATOR_RECOVERED), any());
  }

  @Test
  void retryingAnAttemptThatAlreadyClosedWithoutGradeDoesNotPublishAgain() {
    var attempt = attemptWith(mapper.createArrayNode());
    when(events.alreadyEnqueued(NOT_EVALUATED, attempt.attemptId().toString())).thenReturn(true);

    var outcome = service.retry(attempt);

    assertThat(outcome).isEqualTo(EvaluationOutcome.COMPLETED);
    verify(events, never()).enqueue(any(), anyString(), anyString(), any());
    verify(events, never()).enqueueForCourse(any(), anyString(), anyString(), any(), any());
  }

  @Test
  void retryingAChatWithEvidenceStillEvaluatesIt() {
    when(rubrics.weightsAndPrompts(rubricVersionId)).thenReturn(fullRubric());
    when(models.invoke(eq(ModelFunction.EVALUATOR), anyString(), anyString(), any(), any()))
        .thenReturn(new ModelInvocationResult(scoresWithExplanation(), "fake", "fake-evaluator-v1"));
    var attempt =
        attemptWith(mapper.createArrayNode().add(turn("student", "hola", "completed")));

    var outcome = service.retry(attempt);

    assertThat(outcome).isEqualTo(EvaluationOutcome.COMPLETED);
    verify(events).enqueueForCourse(any(), anyString(), eq("SCORE_CALCULATED"), any(), any());
  }

  @Test
  void theCountersTellNotEvaluatedAttemptsApartAndByReason() {
    service.evaluate(attemptWith(mapper.createArrayNode()));
    service.evaluate(
        attemptWith(mapper.createArrayNode().add(turn("student", "x", "unavailable"))));

    assertThat(counter(EvaluationMetrics.NOT_EVALUATED_COUNTER, "reason", "NO_CHAT")).isEqualTo(1);
    assertThat(
            counter(
                EvaluationMetrics.NOT_EVALUATED_COUNTER, "reason", "NO_USABLE_TUTOR_RESPONSE"))
        .isEqualTo(1);
    assertThat(counter(EvaluationMetrics.ATTEMPTS_COUNTER, "result", "not_evaluated"))
        .isEqualTo(2);
    assertThat(counter(EvaluationMetrics.ATTEMPTS_COUNTER, "result", "scored")).isZero();
  }

  private double counter(String name, String tag, String value) {
    var counter = registry.find(name).tag(tag, value).counter();
    return counter == null ? 0 : counter.count();
  }

  private ScoreNotEvaluated publishedNotEvaluated(ClosedAttempt attempt) {
    var payload = ArgumentCaptor.forClass(Object.class);
    verify(events)
        .enqueueForCourse(
            eq(KafkaTopics.LLM_EVENTS),
            eq(attempt.attemptId().toString()),
            eq(NOT_EVALUATED),
            payload.capture(), any());
    return (ScoreNotEvaluated) payload.getValue();
  }

  private ClosedAttempt attemptWith(JsonNode transcript) {
    return new ClosedAttempt(
        UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), transcript);
  }

  private ObjectNode turn(String role, String content, String outcome) {
    return mapper.createObjectNode().put("role", role).put("content", content).put("outcome", outcome);
  }

  private static List<DimensionInput> fullRubric() {
    return List.of(
        new DimensionInput(Dimension.AUTONOMY, "Autonomía", "razona", null, BigDecimal.valueOf(30)),
        new DimensionInput(Dimension.CLARITY, "Claridad", "precisa", null, BigDecimal.valueOf(25)),
        new DimensionInput(
            Dimension.PROGRESSION, "Progresión", "avanza", null, BigDecimal.valueOf(20)),
        new DimensionInput(
            Dimension.COMPLIANCE, "Cumplimiento", "respeta", null, BigDecimal.valueOf(15)),
        new DimensionInput(
            Dimension.EFFICIENCY, "Eficiencia", "no repite", null, BigDecimal.valueOf(10)));
  }

  private String scoresWithExplanation() {
    ObjectNode node = mapper.createObjectNode();
    ObjectNode justification = node.objectNode();
    for (String key : List.of("autonomy", "clarity", "progression", "compliance", "efficiency")) {
      node.put(key, 70);
      justification.put(key, "Justificación de " + key);
    }
    node.set("justification", justification);
    node.put("confidence", 0.8);
    return node.toString();
  }
}
