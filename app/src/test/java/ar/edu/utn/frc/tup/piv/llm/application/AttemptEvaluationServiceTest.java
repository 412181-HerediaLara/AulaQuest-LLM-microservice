package ar.edu.utn.frc.tup.piv.llm.application;

import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationServiceTestFactory;
import ar.edu.utn.frc.tup.piv.llm.application.model.FunctionModelConfiguration;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorSkillDirectivePort;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluatorSkillDirectives;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.PromptSources;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.FakeModelAdapter;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelConfigRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ModelDeploymentRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RubricVersionRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluationReviewFlagPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationAvailabilityService;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ClosedAttempt;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.EvaluationConfig;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ScoreCalculated;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ScoreDeferred;
import ar.edu.utn.frc.tup.piv.llm.application.model.DeferredRetryAttempt;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.DeferredEvaluationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorIncidentPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationMetrics;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationOutcomeRecorder;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.DimensionCustomInput;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.DimensionInput;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Dimension;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ProviderUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaEventProducer;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/**
 * El evaluador de intentos cerrados: `ATTEMPT_CLOSED` entra, `SCORE_CALCULATED` o `SCORE_DEFERRED`
 * sale por el outbox. Incluye un caso de punta a punta contra el adaptador `fake` real.
 */
class AttemptEvaluationServiceTest {
  /** Sin skills: el prompt queda igual que antes de la US #7638. */
  private static final EvaluatorSkillDirectives NO_SKILLS =
      new EvaluatorSkillDirectives(mock(EvaluatorSkillDirectivePort.class), false, 500, 2000);
  private final ObjectMapper mapper = new ObjectMapper();
  private final UUID rubricVersionId = UUID.randomUUID();
  private final ClosedAttempt attempt =
      new ClosedAttempt(
          UUID.randomUUID(),
          UUID.randomUUID(),
          UUID.randomUUID(),
          UUID.randomUUID(),
          mapper
              .createArrayNode()
              .add(
                  mapper
                      .createObjectNode()
                      .put("role", "student")
                      .put("content", "no entiendo mi recursión")));

  private final RubricVersionRepository rubrics = mock(RubricVersionRepository.class);
  private final ModelInvocationService models = mock(ModelInvocationService.class);
  private final KafkaEventProducer events = mock(KafkaEventProducer.class);
  private final ar.edu.utn.frc.tup.piv.llm.application.port.out.AttemptEvaluationPublicationPort published = mock(ar.edu.utn.frc.tup.piv.llm.application.port.out.AttemptEvaluationPublicationPort.class);
  private final DeferredEvaluationPort deferredQueue = mock(DeferredEvaluationPort.class);
  private final EvaluatorIncidentPort incidents = mock(EvaluatorIncidentPort.class);
  private final EvaluationAvailabilityService availability =
      mock(EvaluationAvailabilityService.class);
  private final EvaluationOutcomeRecorder outcomes =
      new EvaluationOutcomeRecorder(
          events, deferredQueue, incidents,
          new EvaluationMetrics(null), mock(EvaluationReviewFlagPort.class),
          availability);
  private final AttemptEvaluationService service =
      new AttemptEvaluationService(
          new PromptSources(rubrics, NO_SKILLS),
          models,
          published,
          mapper,
          new EvaluationConfig(rubricVersionId, Duration.ofMillis(1000), Duration.ofMinutes(30), true, 40),
          outcomes);

  @Test
  void aRetryWhoseCalibrationIsNoLongerValidWaitsForItAndNeverInvokesTheModel() {
    when(availability.queueWhenUnavailable(
            attempt.attemptId(), attempt.challengeId(), attempt.attemptId()))
        .thenReturn(true);

    var outcome = service.retry(attempt);

    assertThat(outcome).isEqualTo(AttemptEvaluationService.EvaluationOutcome.CALIBRATION_PENDING);
    verify(models, never()).invoke(any(), any(), any(), any(), any());
    verify(events, never()).enqueue(any(), anyString(), anyString(), any());
    verify(events, never()).enqueueForCourse(any(), anyString(), anyString(), any(), any());
    verify(deferredQueue).markCompleted(attempt.attemptId());
  }

  @Test
  void aRetryOfAnAttemptResolvedMeanwhileIsNotQueuedForCalibration() {
    when(published.alreadyEvaluated(attempt.attemptId())).thenReturn(true);
    when(availability.queueWhenUnavailable(any(), any(), any())).thenReturn(true);

    var outcome = service.retry(attempt);

    assertThat(outcome).isEqualTo(AttemptEvaluationService.EvaluationOutcome.COMPLETED);
    verify(availability, never()).queueWhenUnavailable(any(), any(), any());
    verify(models, never()).invoke(any(), any(), any(), any(), any());
  }

  @Test
  void theRetryTakesTheAttemptLockBeforeLookingAtTheCalibration() {
    when(availability.queueWhenUnavailable(any(), any(), any())).thenReturn(true);

    service.retry(attempt);

    var order = org.mockito.Mockito.inOrder(published, availability);
    order.verify(published).lockAttempt(attempt.attemptId());
    order.verify(availability).queueWhenUnavailable(any(), any(), any());
  }

  @Test
  void aRetryWithoutEvidenceClosesWithoutConsultingTheCalibration() {
    var withoutEvidence =
        new ClosedAttempt(
            attempt.attemptId(),
            attempt.courseCohortId(),
            attempt.learnerId(),
            attempt.challengeId(),
            mapper.createArrayNode());
    when(availability.queueWhenUnavailable(any(), any(), any())).thenReturn(true);

    var outcome = service.retry(withoutEvidence);

    assertThat(outcome).isEqualTo(AttemptEvaluationService.EvaluationOutcome.NOT_EVALUATED);
    verify(availability, never()).queueWhenUnavailable(any(), any(), any());
    verify(models, never()).invoke(any(), any(), any(), any(), any());
  }

  @Test
  void theModelCallIsAttributedToTheEvaluatorDomainTheCourseAndTheLearner() {
    when(rubrics.weightsAndPrompts(rubricVersionId)).thenReturn(fullRubric());
    var seen = new java.util.ArrayList<AiCallAttribution>();
    when(models.invoke(eq(ModelFunction.EVALUATOR), anyString(), anyString(), any(), any()))
        .thenAnswer(
            invocation -> {
              seen.add(AiCallScope.current());
              return new ModelInvocationResult(
                  withExplanation(
                      "{\"autonomy\":80,\"clarity\":60,\"progression\":40,\"compliance\":100,\"efficiency\":20}"),
                  "fake",
                  "fake-evaluator-v1");
            });

    service.evaluate(attempt);

    assertThat(seen).hasSize(1);
    assertThat(seen.getFirst().domain()).isEqualTo(AiCallDomain.EVALUATOR);
    assertThat(seen.getFirst().courseCohortId()).isEqualTo(attempt.courseCohortId());
    assertThat(seen.getFirst().userId()).isEqualTo(attempt.learnerId());
    assertThat(AiCallScope.current()).isEqualTo(AiCallAttribution.NONE);
  }

  @Test
  void aValidEvaluationPublishesTheScoreKeyedByCohortWithTheWeightedAggregate() {
    when(rubrics.weightsAndPrompts(rubricVersionId)).thenReturn(fullRubric());
    when(models.invoke(eq(ModelFunction.EVALUATOR), anyString(), anyString(), any(), any()))
        .thenReturn(
            new ModelInvocationResult(
                withExplanation("{\"autonomy\":80,\"clarity\":60,\"progression\":40,\"compliance\":100,\"efficiency\":20}"),
                "fake",
                "fake-evaluator-v1"));

    service.evaluate(attempt);

    var payload = ArgumentCaptor.forClass(Object.class);
    verify(events)
        .enqueueForCourse(
            eq(KafkaTopics.LLM_EVENTS),
            eq(attempt.attemptId().toString()),
            eq("SCORE_CALCULATED"),
            payload.capture(), any());
    var score = (ScoreCalculated) payload.getValue();
    assertThat(score.attemptId()).isEqualTo(attempt.attemptId());
    assertThat(score.learnerId()).isEqualTo(attempt.learnerId());
    assertThat(score.rubricVersionId()).isEqualTo(rubricVersionId);
    assertThat(score.rubricKind()).isEqualTo(ar.edu.utn.frc.tup.piv.llm.application.service.RubricKind.DEFAULT_INSTITUTIONAL);
    assertThat(score.score()).isEqualTo(64);
    assertThat(score.dimensions()).containsEntry("autonomy", 80).containsEntry("efficiency", 20);
    assertThat(score.evaluator().provider()).isEqualTo("fake");
  }

  @Test
  void aModularCustomRubricWithNDimensionsEvaluatesCorrectly() {
    when(rubrics.rubricKindOf(rubricVersionId)).thenReturn("MODULAR_CUSTOM");
    when(rubrics.effectiveDimensions(rubricVersionId))
        .thenReturn(
            List.of(
                new DimensionCustomInput("design", "Diseño", "arquitectura clara", null, BigDecimal.valueOf(50)),
                new DimensionCustomInput("tests", "Testing", "cobertura adecuada", null, BigDecimal.valueOf(30)),
                new DimensionCustomInput("syntax", "Sintaxis", "convenciones de estilo", null, BigDecimal.valueOf(20))));
    when(models.invoke(eq(ModelFunction.EVALUATOR), anyString(), anyString(), any(), any()))
        .thenReturn(
            new ModelInvocationResult(
                withExplanation("{\"design\":90,\"tests\":80,\"syntax\":70}"),
                "fake",
                "fake-evaluator-v1"));

    service.evaluate(attempt);

    var payload = ArgumentCaptor.forClass(Object.class);
    verify(events)
        .enqueueForCourse(
            eq(KafkaTopics.LLM_EVENTS),
            eq(attempt.attemptId().toString()),
            eq("SCORE_CALCULATED"),
            payload.capture(), any());
    var score = (ScoreCalculated) payload.getValue();
    assertThat(score.rubricKind()).isEqualTo(ar.edu.utn.frc.tup.piv.llm.application.service.RubricKind.MODULAR_CUSTOM);
    assertThat(score.score()).isEqualTo(83); // 90*0.5 + 80*0.3 + 70*0.2 = 45 + 24 + 14 = 83
    assertThat(score.dimensions()).containsEntry("design", 90).containsEntry("tests", 80).containsEntry("syntax", 70);
  }

  @Test
  void theTranscriptReachesTheModelUntruncated() {
    when(rubrics.weightsAndPrompts(rubricVersionId)).thenReturn(fullRubric());
    when(models.invoke(eq(ModelFunction.EVALUATOR), anyString(), anyString(), any(), any()))
        .thenReturn(
            new ModelInvocationResult(
                withExplanation("{\"autonomy\":1,\"clarity\":1,\"progression\":1,\"compliance\":1,\"efficiency\":1}"),
                "fake",
                "fake-evaluator-v1"));

    service.evaluate(attempt);

    var userPrompt = ArgumentCaptor.forClass(String.class);
    verify(models).invoke(eq(ModelFunction.EVALUATOR), anyString(), userPrompt.capture(), any(), any());
    assertThat(userPrompt.getValue()).contains("no entiendo mi recursión");
  }

  @Test
  void aModelThatIsDownDefersTheAttemptInsteadOfFailingTheConsumer() {
    when(rubrics.weightsAndPrompts(rubricVersionId)).thenReturn(fullRubric());
    when(models.invoke(eq(ModelFunction.EVALUATOR), anyString(), anyString(), any(), any()))
        .thenThrow(new ProviderUnavailableException("groq caído"));

    service.evaluate(attempt);

    assertThat(deferred().reason()).isEqualTo("MODEL_UNAVAILABLE");
  }

  private static final String FULL_SCORES =
      "{\"autonomy\":80,\"clarity\":60,\"progression\":40,\"compliance\":100,\"efficiency\":20}";

  @Test
  void aSchemaBreakingAnswerIsAskedAgainOnceAndTheSecondOneIsPublished() {
    when(rubrics.weightsAndPrompts(rubricVersionId)).thenReturn(fullRubric());
    when(models.invoke(eq(ModelFunction.EVALUATOR), anyString(), anyString(), any(), any()))
        .thenThrow(new ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidModelResponseException("schema"))
        .thenReturn(new ModelInvocationResult(withExplanation(FULL_SCORES), "fake", "fake-evaluator-v1"));

    var outcome = service.evaluate(attempt);

    assertThat(outcome).isEqualTo(AttemptEvaluationService.EvaluationOutcome.COMPLETED);
    verify(models, org.mockito.Mockito.times(2))
        .invoke(eq(ModelFunction.EVALUATOR), anyString(), anyString(), any(), any());
    verify(events)
        .enqueueForCourse(anyString(), anyString(), eq("SCORE_CALCULATED"), any(), any());
    verify(events, never())
        .enqueueForCourse(anyString(), anyString(), eq("SCORE_DEFERRED"), any(), any());
  }

  @Test
  void aSchemaBreakingAnswerTwiceInARowIsDeferredAfterExactlyTwoCalls() {
    when(rubrics.weightsAndPrompts(rubricVersionId)).thenReturn(fullRubric());
    when(models.invoke(eq(ModelFunction.EVALUATOR), anyString(), anyString(), any(), any()))
        .thenThrow(new ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidModelResponseException("schema"));

    var outcome = service.evaluate(attempt);

    assertThat(outcome).isEqualTo(AttemptEvaluationService.EvaluationOutcome.DEFERRED);
    assertThat(deferred().reason()).isEqualTo("INVALID_MODEL_RESPONSE");
    verify(models, org.mockito.Mockito.times(2))
        .invoke(eq(ModelFunction.EVALUATOR), anyString(), anyString(), any(), any());
  }

  @Test
  void aTruncatedAnswerIsNotAskedAgainBecauseItWouldBeCutAtTheSamePlace() {
    when(rubrics.weightsAndPrompts(rubricVersionId)).thenReturn(fullRubric());
    when(models.invoke(eq(ModelFunction.EVALUATOR), anyString(), anyString(), any(), any()))
        .thenThrow(new ar.edu.utn.frc.tup.piv.llm.domain.ai.TruncatedModelResponseException());

    service.evaluate(attempt);

    assertThat(deferred().reason()).isEqualTo("INVALID_MODEL_RESPONSE");
    verify(models, org.mockito.Mockito.times(1))
        .invoke(eq(ModelFunction.EVALUATOR), anyString(), anyString(), any(), any());
  }

  @Test
  void anUnavailableModelIsNotAskedAgain() {
    when(rubrics.weightsAndPrompts(rubricVersionId)).thenReturn(fullRubric());
    when(models.invoke(eq(ModelFunction.EVALUATOR), anyString(), anyString(), any(), any()))
        .thenThrow(new ProviderUnavailableException("down"));

    service.evaluate(attempt);

    assertThat(deferred().reason()).isEqualTo("MODEL_UNAVAILABLE");
    verify(models, org.mockito.Mockito.times(1))
        .invoke(eq(ModelFunction.EVALUATOR), anyString(), anyString(), any(), any());
  }

  @Test
  void aResponseThatIsNotJsonIsDeferredAsInvalid() {
    when(rubrics.weightsAndPrompts(rubricVersionId)).thenReturn(fullRubric());
    when(models.invoke(eq(ModelFunction.EVALUATOR), anyString(), anyString(), any(), any()))
        .thenReturn(new ModelInvocationResult("no soy json", "fake", "fake-evaluator-v1"));

    service.evaluate(attempt);

    assertThat(deferred().reason()).isEqualTo("INVALID_MODEL_RESPONSE");
  }

  @Test
  void aResponseMissingADimensionIsDeferredAsInvalid() {
    when(rubrics.weightsAndPrompts(rubricVersionId)).thenReturn(fullRubric());
    when(models.invoke(eq(ModelFunction.EVALUATOR), anyString(), anyString(), any(), any()))
        .thenReturn(new ModelInvocationResult(withExplanation("{\"autonomy\":80}"), "fake", "fake-evaluator-v1"));

    service.evaluate(attempt);

    assertThat(deferred().reason()).isEqualTo("INVALID_MODEL_RESPONSE");
  }

  // El gateway rechaza el JSON cortado por el tope (ModelInvocationServiceTruncationTest): acá
  // se difiere como inválido y no se publica nada.
  @Test
  void aTruncatedResponseRejectedByTheGatewayIsDeferredAsInvalid() {
    when(rubrics.weightsAndPrompts(rubricVersionId)).thenReturn(fullRubric());
    when(models.invoke(eq(ModelFunction.EVALUATOR), anyString(), anyString(), any(), any()))
        .thenThrow(new ar.edu.utn.frc.tup.piv.llm.domain.ai.TruncatedModelResponseException());

    var outcome = service.evaluate(attempt);

    assertThat(outcome).isEqualTo(AttemptEvaluationService.EvaluationOutcome.DEFERRED);
    assertThat(deferred().reason()).isEqualTo("INVALID_MODEL_RESPONSE");
    verify(published, never()).publish(any(ar.edu.utn.frc.tup.piv.llm.application.model.PublishedEvaluation.class),
        any(ar.edu.utn.frc.tup.piv.llm.application.model.EvaluationExplanation.class));
  }

  @Test
  void aRubricWithoutDimensionsIsDeferredWithoutCallingTheModel() {
    when(rubrics.weightsAndPrompts(rubricVersionId)).thenReturn(List.of());

    service.evaluate(attempt);

    assertThat(deferred().reason()).isEqualTo("RUBRIC_UNAVAILABLE");
    verify(models, never()).invoke(any(), anyString(), anyString(), any(), any());
  }

  @Test
  void theDeferralCarriesTheAttemptAndWhenToRetry() {
    when(rubrics.weightsAndPrompts(rubricVersionId)).thenReturn(List.of());

    service.evaluate(attempt);

    var deferral = deferred();
    assertThat(deferral.attemptId()).isEqualTo(attempt.attemptId());
    assertThat(deferral.courseCohortId()).isEqualTo(attempt.courseCohortId());
    assertThat(deferral.retryFrom()).isNotBlank();
  }

  @Test
  void theRealFakeAdapterProducesAScoreEndToEndWithoutAnyProvider() {
    var configs = mock(FunctionModelConfigRepository.class);
    var deployments = mock(ModelDeploymentRepository.class);
    var cfg1 = asignado(deployments, "fake", "fake-evaluator-v1", "1", true);
    when(configs.findConfiguration(ModelFunction.EVALUATOR)).thenReturn(Optional.of(cfg1));
    var withFake =
        new AttemptEvaluationService(
            new PromptSources(rubrics, NO_SKILLS),
            ModelInvocationServiceTestFactory.create(configs, deployments, new FakeModelAdapter()),
            published,
          mapper,
          new EvaluationConfig(rubricVersionId, Duration.ofMillis(1000), Duration.ofMinutes(30), true, 40),
          outcomes);
    when(rubrics.weightsAndPrompts(rubricVersionId)).thenReturn(fullRubric());

    withFake.evaluate(attempt);

    var payload = ArgumentCaptor.forClass(Object.class);
    verify(events)
        .enqueueForCourse(
            eq(KafkaTopics.LLM_EVENTS),
            eq(attempt.attemptId().toString()),
            eq("SCORE_CALCULATED"),
            payload.capture(), any());
    var score = (ScoreCalculated) payload.getValue();
    assertThat(score.score()).isBetween(55, 95);
    assertThat(score.evaluator().model()).isEqualTo("fake-evaluator-v1");
  }

  private ScoreDeferred deferred() {
    var payload = ArgumentCaptor.forClass(Object.class);
    verify(events)
        .enqueueForCourse(
            eq(KafkaTopics.LLM_EVENTS),
            eq(attempt.attemptId().toString()),
            eq("SCORE_DEFERRED"),
            payload.capture(), any());
    return (ScoreDeferred) payload.getValue();
  }

  private static List<DimensionInput> fullRubric() {
    return List.of(
        new DimensionInput(
            Dimension.AUTONOMY, "Autonomía", "razona por sí mismo", null, BigDecimal.valueOf(30)),
        new DimensionInput(
            Dimension.CLARITY, "Claridad", "consulta con precisión", null, BigDecimal.valueOf(25)),
        new DimensionInput(
            Dimension.PROGRESSION,
            "Progresión",
            "avanza entre mensajes",
            null,
            BigDecimal.valueOf(20)),
        new DimensionInput(
            Dimension.COMPLIANCE,
            "Cumplimiento",
            "respeta los límites",
            null,
            BigDecimal.valueOf(15)),
        new DimensionInput(
            Dimension.EFFICIENCY,
            "Eficiencia",
            "no repite consultas",
            null,
            BigDecimal.valueOf(10)));
  }

  /**
   * Desde la V26 la asignación función→modelo guarda el id del despliegue; proveedor y modelo se
   * leen de {@code ModelDeploymentRepository}. Registra el despliegue en el mock y devuelve el
   * Config correspondiente.
   */
  private static FunctionModelConfiguration asignado(
      ModelDeploymentRepository deployments,
      String provider,
      String modelId,
      String modelVersion,
      boolean enabled) {
    UUID deploymentId = UUID.randomUUID();
    // doReturn/when: este helper se invoca dentro de otro when(...), y Mockito no admite when()
    // anidado.
    doReturn(
            Optional.of(
                new ModelDeploymentSummary(
                    deploymentId, provider, modelId, modelVersion, "ENABLED")))
        .when(deployments)
        .byId(deploymentId);
    return new FunctionModelConfiguration(deploymentId, enabled);
  }
  @Test
  void aSuccessfulEvaluationIsPersistedAsAHeaderRowPlusOneRowPerDimension() {
    when(rubrics.weightsAndPrompts(rubricVersionId)).thenReturn(fullRubric());
    when(models.invoke(eq(ModelFunction.EVALUATOR), anyString(), anyString(), any(), any()))
        .thenReturn(new ModelInvocationResult(withExplanation("{\"autonomy\":80,\"clarity\":60,\"progression\":40,\"compliance\":100,\"efficiency\":20}"), "fake", "fake-evaluator-v1"));

    service.evaluate(attempt);

    var evaluationCaptor = ArgumentCaptor.forClass(ar.edu.utn.frc.tup.piv.llm.application.model.PublishedEvaluation.class);
    verify(published).publish(evaluationCaptor.capture(), any());
    var row = evaluationCaptor.getValue();

    assertThat(row.attemptId()).isEqualTo(attempt.attemptId());
    assertThat(row.courseCohortId()).isEqualTo(attempt.courseCohortId());
    assertThat(row.learnerId()).isEqualTo(attempt.learnerId());
    assertThat(row.rubricVersionId()).isEqualTo(rubricVersionId);
    assertThat(row.rubricKind()).isEqualTo("DEFAULT_INSTITUTIONAL");
    assertThat(row.provider()).isEqualTo("fake");
    assertThat(row.modelVersionId()).isEqualTo("fake-evaluator-v1");
    assertThat(row.score()).isEqualTo(64);
    assertThat(row.dimensions()).hasSize(5);
  }

  @Test
  void theDimensionRowsCarryTheDisplayOrderOneToNInRubricOrder() {
    when(rubrics.rubricKindOf(rubricVersionId)).thenReturn("MODULAR_CUSTOM");
    when(rubrics.effectiveDimensions(rubricVersionId))
        .thenReturn(List.of(
                new DimensionCustomInput("design", "Diseño", "arquitectura", null, BigDecimal.valueOf(50)),
                new DimensionCustomInput("tests", "Testing", "cobertura", null, BigDecimal.valueOf(30)),
                new DimensionCustomInput("syntax", "Sintaxis", "estilo", null, BigDecimal.valueOf(20))));
    when(models.invoke(eq(ModelFunction.EVALUATOR), anyString(), anyString(), any(), any()))
        .thenReturn(new ModelInvocationResult(withExplanation("{\"design\":90,\"tests\":80,\"syntax\":70}"), "fake", "fake-evaluator-v1"));

    service.evaluate(attempt);

    var evaluationCaptor = ArgumentCaptor.forClass(ar.edu.utn.frc.tup.piv.llm.application.model.PublishedEvaluation.class);
    verify(published).publish(evaluationCaptor.capture(), any());
    var row = evaluationCaptor.getValue();

    assertThat(row.dimensions().get(0).displayOrder()).isEqualTo(1);
    assertThat(row.dimensions().get(0).dimensionKey()).isEqualTo("design");
    assertThat(row.dimensions().get(1).displayOrder()).isEqualTo(2);
    assertThat(row.dimensions().get(1).dimensionKey()).isEqualTo("tests");
    assertThat(row.dimensions().get(2).displayOrder()).isEqualTo(3);
    assertThat(row.dimensions().get(2).dimensionKey()).isEqualTo("syntax");
  }

  @Test
  void thePersistedEvaluationCarriesTheSha256OfTheTranscript() throws Exception {
    when(rubrics.weightsAndPrompts(rubricVersionId)).thenReturn(fullRubric());
    when(models.invoke(eq(ModelFunction.EVALUATOR), anyString(), anyString(), any(), any()))
        .thenReturn(new ModelInvocationResult(withExplanation("{\"autonomy\":80,\"clarity\":60,\"progression\":40,\"compliance\":100,\"efficiency\":20}"), "fake", "fake-evaluator-v1"));

    service.evaluate(attempt);

    var evaluationCaptor = ArgumentCaptor.forClass(ar.edu.utn.frc.tup.piv.llm.application.model.PublishedEvaluation.class);
    verify(published).publish(evaluationCaptor.capture(), any());
    var row = evaluationCaptor.getValue();

    String expectedHash = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(attempt.transcript().toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    assertThat(row.evaluatedContentHash()).isEqualTo(expectedHash);
  }

  @Test
  void aPersistedEvaluationKeepsTheDecimalWeightsOfTheRubric() {
    when(rubrics.rubricKindOf(rubricVersionId)).thenReturn("MODULAR_CUSTOM");
    when(rubrics.effectiveDimensions(rubricVersionId))
        .thenReturn(List.of(
                new DimensionCustomInput("design", "Diseño", "arquitectura", null, new BigDecimal("33.33")),
                new DimensionCustomInput("tests", "Testing", "cobertura", null, new BigDecimal("33.33")),
                new DimensionCustomInput("syntax", "Sintaxis", "estilo", null, new BigDecimal("33.34"))));
    when(models.invoke(eq(ModelFunction.EVALUATOR), anyString(), anyString(), any(), any()))
        .thenReturn(new ModelInvocationResult(withExplanation("{\"design\":90,\"tests\":80,\"syntax\":70}"), "fake", "fake-evaluator-v1"));

    service.evaluate(attempt);

    var evaluationCaptor = ArgumentCaptor.forClass(ar.edu.utn.frc.tup.piv.llm.application.model.PublishedEvaluation.class);
    verify(published).publish(evaluationCaptor.capture(), any());
    var row = evaluationCaptor.getValue();

    assertThat(row.dimensions().get(0).weight()).isEqualByComparingTo(new BigDecimal("33.33"));
    assertThat(row.dimensions().get(1).weight()).isEqualByComparingTo(new BigDecimal("33.33"));
    assertThat(row.dimensions().get(2).weight()).isEqualByComparingTo(new BigDecimal("33.34"));
  }

  @Test
  void aDuplicateAttemptDoesNotInvokeTheModelAgain() {
    when(rubrics.weightsAndPrompts(rubricVersionId)).thenReturn(fullRubric());
    when(published.alreadyEvaluated(attempt.attemptId())).thenReturn(true);

    service.evaluate(attempt);

    verify(models, never()).invoke(any(), anyString(), anyString(), any(), any());
    verify(events, never()).enqueue(any(), anyString(), anyString(), any());
    verify(events, never()).enqueueForCourse(any(), anyString(), anyString(), any(), any());
  }

  @Test
  void aDeferredAttemptPersistsNothing() {
    when(rubrics.rubricKindOf(rubricVersionId)).thenReturn("MODULAR_CUSTOM");
    when(rubrics.effectiveDimensions(rubricVersionId))
        .thenReturn(List.of(new DimensionCustomInput("design", "Diseño", "arquitectura", null, new BigDecimal("10.00"))));

    service.evaluate(attempt);

    verify(published, never()).publish(any(ar.edu.utn.frc.tup.piv.llm.application.model.PublishedEvaluation.class), any(ar.edu.utn.frc.tup.piv.llm.application.model.EvaluationExplanation.class));
  }

  @Test
  void theEvaluationIsPersistedBeforeTheScoreIsEnqueued() {
    when(rubrics.weightsAndPrompts(rubricVersionId)).thenReturn(fullRubric());
    when(models.invoke(eq(ModelFunction.EVALUATOR), anyString(), anyString(), any(), any()))
        .thenReturn(new ModelInvocationResult(withExplanation("{\"autonomy\":80,\"clarity\":60,\"progression\":40,\"compliance\":100,\"efficiency\":20}"), "fake", "fake-evaluator-v1"));

    service.evaluate(attempt);

    var order = org.mockito.Mockito.inOrder(published, events);
    order.verify(published).publish(
        any(ar.edu.utn.frc.tup.piv.llm.application.model.PublishedEvaluation.class),
        any(ar.edu.utn.frc.tup.piv.llm.application.model.EvaluationExplanation.class));
    order.verify(events).enqueueForCourse(any(), anyString(), eq("SCORE_CALCULATED"), any(), any());
  }

  @BeforeEach
  void appendInsertsByDefault() {
    when(published.publish(any(ar.edu.utn.frc.tup.piv.llm.application.model.PublishedEvaluation.class), any(ar.edu.utn.frc.tup.piv.llm.application.model.EvaluationExplanation.class))).thenReturn(Optional.of(UUID.randomUUID()));
  }

  @Test
  void aConcurrentConsumerThatAlreadyStoredTheEvaluationPublishesNoSecondScore() {
    when(rubrics.weightsAndPrompts(rubricVersionId)).thenReturn(fullRubric());
    when(models.invoke(eq(ModelFunction.EVALUATOR), anyString(), anyString(), any(), any()))
        .thenReturn(new ModelInvocationResult(withExplanation("{\"autonomy\":80,\"clarity\":60,\"progression\":40,\"compliance\":100,\"efficiency\":20}"), "fake", "fake-evaluator-v1"));
    when(published.publish(any(ar.edu.utn.frc.tup.piv.llm.application.model.PublishedEvaluation.class), any(ar.edu.utn.frc.tup.piv.llm.application.model.EvaluationExplanation.class))).thenReturn(Optional.empty());

    service.evaluate(attempt);

    verify(events, never()).enqueue(any(), anyString(), anyString(), any());

    verify(events, never()).enqueueForCourse(any(), anyString(), anyString(), any(), any());
    verify(deferredQueue).markCompleted(attempt.attemptId());
  }

  @Test
  void rubricKeysWithUpperCaseAreNormalizedSoTheModelAnswerIsAccepted() {
    when(rubrics.rubricKindOf(rubricVersionId)).thenReturn("MODULAR_CUSTOM");
    when(rubrics.effectiveDimensions(rubricVersionId))
        .thenReturn(List.of(
            new DimensionCustomInput("Claridad", "Claridad", "se entiende", null, BigDecimal.valueOf(60)),
            new DimensionCustomInput("Diseño", "Diseño", "arquitectura", null, BigDecimal.valueOf(40))));
    var userPrompt = ArgumentCaptor.forClass(String.class);
    var systemPrompt = ArgumentCaptor.forClass(String.class);
    when(models.invoke(eq(ModelFunction.EVALUATOR), systemPrompt.capture(), userPrompt.capture(), any(), any()))
        .thenReturn(new ModelInvocationResult(withExplanation("{\"claridad\":80,\"diseño\":60}"), "fake", "fake-evaluator-v1"));

    service.evaluate(attempt);

    assertThat(systemPrompt.getValue()).contains("claridad, diseño").doesNotContain("Claridad,");
    var payload = ArgumentCaptor.forClass(Object.class);
    verify(events).enqueueForCourse(eq(KafkaTopics.LLM_EVENTS), anyString(), eq("SCORE_CALCULATED"), payload.capture(), any());
    assertThat(((ScoreCalculated) payload.getValue()).dimensions()).containsOnlyKeys("claridad", "diseño");
  }

  @Test
  void aRubricKeyWithSpacesIsDeferredAsRubricUnavailable() {
    when(rubrics.rubricKindOf(rubricVersionId)).thenReturn("MODULAR_CUSTOM");
    when(rubrics.effectiveDimensions(rubricVersionId))
        .thenReturn(List.of(
            new DimensionCustomInput("buen diseño", "Diseño", "arquitectura", null, BigDecimal.valueOf(100))));

    service.evaluate(attempt);

    assertThat(deferred().reason()).isEqualTo("RUBRIC_UNAVAILABLE");
    verify(models, never()).invoke(any(), anyString(), anyString(), any(), any());
  }

  @org.junit.jupiter.params.ParameterizedTest
  @org.junit.jupiter.params.provider.ValueSource(strings = {"confidence", "justification", "Confidence"})
  void aReservedRubricKeyIsDeferredAsRubricUnavailable(String reservedKey) {
    when(rubrics.rubricKindOf(rubricVersionId)).thenReturn("MODULAR_CUSTOM");
    when(rubrics.effectiveDimensions(rubricVersionId))
        .thenReturn(List.of(
            new DimensionCustomInput(reservedKey, "Reservada", "criterio", null, new BigDecimal("50")),
            new DimensionCustomInput("design", "Diseño", "arquitectura", null, new BigDecimal("50"))));

    service.evaluate(attempt);

    assertThat(deferred().reason()).isEqualTo("RUBRIC_UNAVAILABLE");
    verify(models, never()).invoke(any(), anyString(), anyString(), any(), any());
  }

  @Test
  void weightsWithMoreThanTwoDecimalsAreDeferredAsRubricUnavailable() {
    when(rubrics.rubricKindOf(rubricVersionId)).thenReturn("MODULAR_CUSTOM");
    when(rubrics.effectiveDimensions(rubricVersionId))
        .thenReturn(List.of(
            new DimensionCustomInput("design", "Diseño", "a", null, new BigDecimal("33.333")),
            new DimensionCustomInput("tests", "Testing", "b", null, new BigDecimal("33.333")),
            new DimensionCustomInput("syntax", "Sintaxis", "c", null, new BigDecimal("33.334"))));

    service.evaluate(attempt);

    assertThat(deferred().reason()).isEqualTo("RUBRIC_UNAVAILABLE");
    verify(published, never()).publish(any(ar.edu.utn.frc.tup.piv.llm.application.model.PublishedEvaluation.class), any(ar.edu.utn.frc.tup.piv.llm.application.model.EvaluationExplanation.class));
  }

  /** Agrega a una respuesta de puntajes la justificación por dimensión y la confianza (US #4423). */
  private static String withExplanation(String scoresJson) {
    try {
      var node = (com.fasterxml.jackson.databind.node.ObjectNode) new ObjectMapper().readTree(scoresJson);
      var justification = node.objectNode();
      node.fieldNames().forEachRemaining(key -> justification.put(key, "Justificación de " + key));
      node.set("justification", justification);
      node.put("confidence", 0.8);
      return node.toString();
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  @Test
  void theScoreEventCarriesOneJustificationPerDimensionButNoConfidence() throws Exception {
    when(rubrics.weightsAndPrompts(rubricVersionId)).thenReturn(fullRubric());
    when(models.invoke(eq(ModelFunction.EVALUATOR), anyString(), anyString(), any(), any()))
        .thenReturn(new ModelInvocationResult(withExplanation("{\"autonomy\":80,\"clarity\":60,\"progression\":40,\"compliance\":100,\"efficiency\":20}"), "fake", "fake-evaluator-v1"));

    service.evaluate(attempt);

    var payload = ArgumentCaptor.forClass(Object.class);
    verify(events).enqueueForCourse(eq(KafkaTopics.LLM_EVENTS), anyString(), eq("SCORE_CALCULATED"), payload.capture(), any());
    var score = (ScoreCalculated) payload.getValue();
    assertThat(score.justifications())
        .containsOnlyKeys("autonomy", "clarity", "progression", "compliance", "efficiency")
        .containsEntry("clarity", "Justificación de clarity");
    String json = mapper.writeValueAsString(score);
    assertThat(json).contains("\"justifications\"").doesNotContain("confidence", "transcript", "Eres un evaluador");
  }

  @Test
  void theEvaluationIsStoredWithConfidenceEffectivePromptJustificationsAndVersions() throws Exception {
    when(rubrics.weightsAndPrompts(rubricVersionId)).thenReturn(fullRubric());
    var systemPrompt = ArgumentCaptor.forClass(String.class);
    when(models.invoke(eq(ModelFunction.EVALUATOR), systemPrompt.capture(), anyString(), any(), any()))
        .thenReturn(new ModelInvocationResult(withExplanation("{\"autonomy\":80,\"clarity\":60,\"progression\":40,\"compliance\":100,\"efficiency\":20}"), "fake", "fake-evaluator-v1"));

    service.evaluate(attempt);

    var row = ArgumentCaptor.forClass(ar.edu.utn.frc.tup.piv.llm.application.model.PublishedEvaluation.class);
    var explanation = ArgumentCaptor.forClass(ar.edu.utn.frc.tup.piv.llm.application.model.EvaluationExplanation.class);
    verify(published).publish(row.capture(), explanation.capture());
    assertThat(explanation.getValue().confidence()).isEqualByComparingTo("0.80");
    assertThat(explanation.getValue().effectivePrompt()).isEqualTo(systemPrompt.getValue()).contains("\"justification\"");
    assertThat(explanation.getValue().justifications()).hasSize(5).containsEntry("efficiency", "Justificación de efficiency");
    assertThat(explanation.getValue().transcriptJson()).isEqualTo(attempt.transcript().toString());
    assertThat(row.getValue().policyVersion()).isEqualTo(AttemptEvaluationService.POLICY_VERSION);
    String expectedPromptVersion = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
        .digest(systemPrompt.getValue().getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    assertThat(row.getValue().promptVersion()).isEqualTo(expectedPromptVersion);
  }

  @Test
  void aResponseWithoutTheJustificationOfOneDimensionIsDeferredAndNothingIsStored() {
    when(rubrics.weightsAndPrompts(rubricVersionId)).thenReturn(fullRubric());
    when(models.invoke(eq(ModelFunction.EVALUATOR), anyString(), anyString(), any(), any()))
        .thenReturn(new ModelInvocationResult(
            "{\"autonomy\":80,\"clarity\":60,\"progression\":40,\"compliance\":100,\"efficiency\":20,"
                + "\"justification\":{\"autonomy\":\"a\",\"clarity\":\"b\",\"progression\":\"c\",\"compliance\":\"d\"},"
                + "\"confidence\":0.8}",
            "fake", "fake-evaluator-v1"));

    service.evaluate(attempt);

    assertThat(deferred().reason()).isEqualTo("INVALID_MODEL_RESPONSE");
    verify(published, never()).publish(any(ar.edu.utn.frc.tup.piv.llm.application.model.PublishedEvaluation.class), any(ar.edu.utn.frc.tup.piv.llm.application.model.EvaluationExplanation.class));
  }

  @Test
  void theProductionPromptAsksForJustificationAndConfidence() {
    when(rubrics.weightsAndPrompts(rubricVersionId)).thenReturn(fullRubric());
    var systemPrompt = ArgumentCaptor.forClass(String.class);
    when(models.invoke(eq(ModelFunction.EVALUATOR), systemPrompt.capture(), anyString(), any(), any()))
        .thenReturn(new ModelInvocationResult(withExplanation("{\"autonomy\":80,\"clarity\":60,\"progression\":40,\"compliance\":100,\"efficiency\":20}"), "fake", "fake-evaluator-v1"));

    service.evaluate(attempt);

    assertThat(systemPrompt.getValue())
        .startsWith("Eres un evaluador que puntúa una transcripción de tutoría en cinco dimensiones,")
        .contains("\"justification\"", "\"confidence\"", "280 caracteres");
  }

  @Test
  void theEvaluationStoresTheTraceOfTheOperationThatEvaluatedIt() {
    when(rubrics.weightsAndPrompts(rubricVersionId)).thenReturn(fullRubric());
    when(models.invoke(eq(ModelFunction.EVALUATOR), anyString(), anyString(), any(), any()))
        .thenReturn(new ModelInvocationResult(withExplanation("{\"autonomy\":80,\"clarity\":60,\"progression\":40,\"compliance\":100,\"efficiency\":20}"), "fake", "fake-evaluator-v1"));
    String traceparent = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";
    org.slf4j.MDC.put(ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext.REQUEST_ID_MDC_KEY, "req-4423");
    org.slf4j.MDC.put(ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext.TRACEPARENT_MDC_KEY, traceparent);
    try {
      service.evaluate(attempt);
    } finally {
      org.slf4j.MDC.clear();
    }

    var explanation = ArgumentCaptor.forClass(ar.edu.utn.frc.tup.piv.llm.application.model.EvaluationExplanation.class);
    verify(published).publish(any(), explanation.capture());
    assertThat(explanation.getValue().trace().requestId()).isEqualTo("req-4423");
    assertThat(explanation.getValue().trace().traceparent()).isEqualTo(traceparent);
  }
  @Test
  void aSuccessfulEvaluationClosesTheDeferredRowAndReportsCompleted() {
    when(rubrics.weightsAndPrompts(rubricVersionId)).thenReturn(fullRubric());
    when(models.invoke(eq(ModelFunction.EVALUATOR), anyString(), anyString(), any(), any()))
        .thenReturn(new ModelInvocationResult(withExplanation("{\"autonomy\":80,\"clarity\":60,\"progression\":40,\"compliance\":100,\"efficiency\":20}"), "fake", "fake-evaluator-v1"));

    var outcome = service.evaluate(attempt);

    assertThat(outcome).isEqualTo(AttemptEvaluationService.EvaluationOutcome.COMPLETED);
    verify(deferredQueue).markCompleted(attempt.attemptId());
    verify(deferredQueue, never()).enqueue(any(), anyString(), any());
  }

  @Test
  void aModelThatIsDownIsQueuedWithTheSameRetryFromAsTheEventAndOpensAnIncident() {
    when(rubrics.weightsAndPrompts(rubricVersionId)).thenReturn(fullRubric());
    when(models.invoke(eq(ModelFunction.EVALUATOR), anyString(), anyString(), any(), any()))
        .thenThrow(new ProviderUnavailableException("groq caído"));

    var outcome = service.evaluate(attempt);

    assertThat(outcome).isEqualTo(AttemptEvaluationService.EvaluationOutcome.DEFERRED);
    var queued = ArgumentCaptor.forClass(DeferredRetryAttempt.class);
    var retryFrom = ArgumentCaptor.forClass(java.time.Instant.class);
    verify(deferredQueue).enqueue(queued.capture(), eq("MODEL_UNAVAILABLE"), retryFrom.capture());
    assertThat(queued.getValue().attemptId()).isEqualTo(attempt.attemptId());
    assertThat(queued.getValue().transcript()).isEqualTo(attempt.transcript());
    assertThat(retryFrom.getValue().toString()).isEqualTo(deferred().retryFrom());
    verify(incidents).openIncidentIfNone("MODEL_UNAVAILABLE", null);
    verify(deferredQueue, never()).markCompleted(any());
  }

  @Test
  void anInvalidResponseAndAnInvalidRubricAreAlsoQueuedForRetryWithoutAnIncident() {
    when(rubrics.weightsAndPrompts(rubricVersionId)).thenReturn(fullRubric());
    when(models.invoke(eq(ModelFunction.EVALUATOR), anyString(), anyString(), any(), any()))
        .thenReturn(new ModelInvocationResult("no soy json", "fake", "fake-evaluator-v1"));
    service.evaluate(attempt);

    when(rubrics.weightsAndPrompts(rubricVersionId)).thenReturn(List.of());
    service.evaluate(attempt);

    verify(deferredQueue).enqueue(any(), eq("INVALID_MODEL_RESPONSE"), any());
    verify(deferredQueue).enqueue(any(), eq("RUBRIC_UNAVAILABLE"), any());
    verify(incidents, never()).openIncidentIfNone(anyString(), any());
  }

  @Test
  void anAlreadyEvaluatedAttemptClosesItsDeferredRowWithoutEvaluatingAgain() {
    when(published.alreadyEvaluated(attempt.attemptId()))
        .thenReturn(true);

    var outcome = service.evaluate(attempt);

    assertThat(outcome).isEqualTo(AttemptEvaluationService.EvaluationOutcome.COMPLETED);
    verify(deferredQueue).markCompleted(attempt.attemptId());
    verify(deferredQueue, never()).enqueue(any(), anyString(), any());
    verify(models, never()).invoke(any(), anyString(), anyString(), any(), any());
  }

  @Test
  void aModelThatDoesNotAnswerInTimeIsDeferredAsUnavailableUsingTheConfiguredTimeout() {
    when(rubrics.weightsAndPrompts(rubricVersionId)).thenReturn(fullRubric());
    var timeout = ArgumentCaptor.forClass(Duration.class);
    when(models.invoke(eq(ModelFunction.EVALUATOR), anyString(), anyString(), timeout.capture(), any()))
        .thenThrow(new ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException("superó el timeout"));

    var outcome = service.evaluate(attempt);

    assertThat(outcome).isEqualTo(AttemptEvaluationService.EvaluationOutcome.DEFERRED);
    assertThat(timeout.getValue()).isEqualTo(Duration.ofMillis(1000));
    assertThat(deferred().reason()).isEqualTo("MODEL_UNAVAILABLE");
    verify(deferredQueue).enqueue(any(), eq("MODEL_UNAVAILABLE"), any());
    verify(events, never()).enqueueForCourse(any(), anyString(), eq("SCORE_CALCULATED"), any(), any());
  }

  private AttemptEvaluationService serviceWithModularRubricsDisabled() {
    return new AttemptEvaluationService(
        new PromptSources(rubrics, NO_SKILLS),
        models,
        published,
        mapper,
        new EvaluationConfig(rubricVersionId, Duration.ofMillis(1000), Duration.ofMinutes(30), false, 40),
        outcomes);
  }

  @Test
  void withModularRubricsDisabledAModularRubricIsDeferredAndNoScoreIsPublished() {
    when(rubrics.rubricKindOf(rubricVersionId)).thenReturn("MODULAR_CUSTOM");
    when(rubrics.effectiveDimensions(rubricVersionId))
        .thenReturn(List.of(
            new DimensionCustomInput("design", "Diseño", "a", null, BigDecimal.valueOf(60)),
            new DimensionCustomInput("tests", "Testing", "b", null, BigDecimal.valueOf(40))));

    serviceWithModularRubricsDisabled().evaluate(attempt);

    assertThat(deferred().reason()).isEqualTo("RUBRIC_UNAVAILABLE");
    verify(models, never()).invoke(any(), anyString(), anyString(), any(), any());
    verify(events, never()).enqueueForCourse(any(), anyString(), eq("SCORE_CALCULATED"), any(), any());
    verify(published, never()).publish(any(ar.edu.utn.frc.tup.piv.llm.application.model.PublishedEvaluation.class), any(ar.edu.utn.frc.tup.piv.llm.application.model.EvaluationExplanation.class));
  }

  @Test
  void withModularRubricsDisabledTheInstitutionalRubricStillPublishesItsFiveKeys() {
    when(rubrics.weightsAndPrompts(rubricVersionId)).thenReturn(fullRubric());
    when(models.invoke(eq(ModelFunction.EVALUATOR), anyString(), anyString(), any(), any()))
        .thenReturn(new ModelInvocationResult(withExplanation("{\"autonomy\":80,\"clarity\":60,\"progression\":40,\"compliance\":100,\"efficiency\":20}"), "fake", "fake-evaluator-v1"));

    serviceWithModularRubricsDisabled().evaluate(attempt);

    var payload = ArgumentCaptor.forClass(Object.class);
    verify(events).enqueueForCourse(eq(KafkaTopics.LLM_EVENTS), anyString(), eq("SCORE_CALCULATED"), payload.capture(), any());
    assertThat(((ScoreCalculated) payload.getValue()).dimensions())
        .containsOnlyKeys("autonomy", "clarity", "progression", "compliance", "efficiency");
  }

  @Test
  void anUnexpectedFailureQueuesTheAttemptForRetryAfterTheConfiguredDelayWithoutAnyEvent() {
    var before = java.time.Instant.now();

    service.deferAfterUnexpectedFailure(attempt);

    var retryFrom = ArgumentCaptor.forClass(java.time.Instant.class);
    verify(deferredQueue)
        .enqueue(any(), eq(EvaluationOutcomeRecorder.UNEXPECTED_ERROR), retryFrom.capture());
    assertThat(retryFrom.getValue())
        .isBetween(before.plus(Duration.ofMinutes(30)), java.time.Instant.now().plus(Duration.ofMinutes(30)));
    verify(events, never()).enqueue(any(), anyString(), anyString(), any());
    verify(events, never()).enqueueForCourse(any(), anyString(), anyString(), any(), any());
  }
}
