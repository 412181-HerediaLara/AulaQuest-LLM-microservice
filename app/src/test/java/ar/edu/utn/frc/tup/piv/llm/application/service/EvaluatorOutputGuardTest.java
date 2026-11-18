package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibratedRubricPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorSkillDirectivePort;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.PromptSources;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.DeferredEvaluationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorIncidentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AttemptEvaluationPublicationPort;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RubricVersionRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluationReviewFlagPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ClosedAttempt;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.EvaluationConfig;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.EvaluationOutcome;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ScoreDeferred;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.Anchor;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.Anchors;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.DimensionInput;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Dimension;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaEventProducer;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;

/** Guarda sobre la respuesta del evaluador (US #4993, tarea #5006): una justificación que copia la
 * rúbrica o el prompt interno no se publica; el intento se difiere por respuesta inválida. */
class EvaluatorOutputGuardTest {
  /** Sin skills: el prompt queda igual que antes de la US #7638. */
  private static final EvaluatorSkillDirectives NO_SKILLS =
      new EvaluatorSkillDirectives(mock(EvaluatorSkillDirectivePort.class), 500, 2000);
  private static final String CRITERION =
      "El alumno razona por sí mismo antes de pedir ayuda y explica qué intentó en cada paso";
  private static final String ANCHOR_BEHAVIOR =
      "Pide la respuesta completa sin haber intentado nada por su cuenta en ningún mensaje";
  private static final String ANCHOR_EXAMPLE =
      "«No sé cómo empezar, pasame el código entero ya resuelto por favor»";

  private final ObjectMapper mapper = new ObjectMapper();
  private final UUID rubricVersionId = UUID.randomUUID();
  private final RubricVersionRepository rubrics = mock(RubricVersionRepository.class);
  private final ModelInvocationService models = mock(ModelInvocationService.class);
  private final KafkaEventProducer events = mock(KafkaEventProducer.class);
  private final AttemptEvaluationPublicationPort published = mock(AttemptEvaluationPublicationPort.class);
  private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
  private final EvaluationOutcomeRecorder outcomes =
      new EvaluationOutcomeRecorder(
          events,
          mock(DeferredEvaluationPort.class),
          mock(EvaluatorIncidentPort.class),
          new EvaluationMetrics(registry),
          mock(EvaluationReviewFlagPort.class),
          mock(EvaluationAvailabilityService.class));
  private final AttemptEvaluationService service = serviceWith(evaluationConfig(40));
  private final ClosedAttempt attempt =
      new ClosedAttempt(
          UUID.randomUUID(),
          UUID.randomUUID(),
          UUID.randomUUID(),
          UUID.randomUUID(),
          mapper
              .createArrayNode()
              .add(mapper.createObjectNode().put("role", "student").put("content", "no entiendo")));

  private EvaluationConfig evaluationConfig(int minLeakChars) {
    return new EvaluationConfig(
        rubricVersionId, Duration.ofSeconds(1), Duration.ofMinutes(30), minLeakChars);
  }

  private AttemptEvaluationService serviceWith(EvaluationConfig config) {
    return new AttemptEvaluationService(
        new PromptSources(rubrics, NO_SKILLS, mock(CalibratedRubricPort.class)),
        models, published, mapper, config, outcomes);
  }

  @BeforeEach
  void aRubricWithLongCriteriaAndAnchors() {
    var anchors =
        new Anchors(new Anchor(ANCHOR_BEHAVIOR, 20, ANCHOR_EXAMPLE), null, new Anchor("Bien", 90, null));
    when(rubrics.weightsAndPrompts(rubricVersionId))
        .thenReturn(
            Arrays.stream(Dimension.values())
                .map(
                    d ->
                        new DimensionInput(
                            d,
                            d.name(),
                            d == Dimension.AUTONOMY ? CRITERION : "criterio corto",
                            d == Dimension.AUTONOMY ? anchors : null,
                            BigDecimal.valueOf(20)))
                .toList());
    when(published.publish(any(), any())).thenReturn(Optional.of(UUID.randomUUID()));
  }

  /** Respuesta válida del evaluador con la justificación de `autonomy` indicada. */
  private void theModelJustifiesAutonomyWith(String... justifications) {
    var stub = when(models.invoke(eq(ModelFunction.EVALUATOR), anyString(), anyString(), any(), any()));
    for (String justification : justifications) {
      ObjectNode reply = mapper.createObjectNode();
      ObjectNode texts = mapper.createObjectNode();
      for (Dimension d : Dimension.values()) {
        String key = d.name().toLowerCase(java.util.Locale.ROOT);
        reply.put(key, 70);
        texts.put(key, d == Dimension.AUTONOMY ? justification : "Se observa en los mensajes.");
      }
      reply.set("justification", texts);
      reply.put("confidence", 0.8);
      stub = stub.thenReturn(new ModelInvocationResult(reply.toString(), "fake", "fake-evaluator-v1"));
    }
  }

  private double leaks() {
    var counter = registry.find(EvaluationMetrics.JUSTIFICATION_LEAKS_COUNTER).counter();
    return counter == null ? 0.0 : counter.count();
  }

  private void assertDeferredAsInvalidResponseAndNothingPublished() {
    var payload = ArgumentCaptor.forClass(Object.class);
    verify(events)
        .enqueueForCourse(eq(KafkaTopics.LLM_EVENTS), anyString(), eq("SCORE_DEFERRED"), payload.capture(), any());
    assertThat(((ScoreDeferred) payload.getValue()).reason()).isEqualTo("INVALID_MODEL_RESPONSE");
    verify(events, never()).enqueueForCourse(anyString(), anyString(), eq("SCORE_CALCULATED"), any(), any());
    verify(published, never()).publish(any(), any());
  }

  @Test
  void aJustificationThatCopiesACriterionDefersTheAttemptAndPublishesNothing() {
    theModelJustifiesAutonomyWith("Según la rúbrica: " + CRITERION.toUpperCase(java.util.Locale.ROOT));

    assertThat(service.evaluate(attempt)).isEqualTo(EvaluationOutcome.DEFERRED);

    assertDeferredAsInvalidResponseAndNothingPublished();
    assertThat(leaks()).isEqualTo(1.0);
  }

  @Test
  void aJustificationThatCopiesAnAnchorBehaviorOrExampleIsALeakToo() {
    theModelJustifiesAutonomyWith("Coincide con: " + ANCHOR_BEHAVIOR, "Como en: " + ANCHOR_EXAMPLE);

    assertThat(service.evaluate(attempt)).isEqualTo(EvaluationOutcome.DEFERRED);
    assertThat(service.retry(attempt)).isEqualTo(EvaluationOutcome.DEFERRED);

    assertThat(leaks()).isEqualTo(2.0);
    verify(published, never()).publish(any(), any());
  }

  @Test
  void aJustificationThatReturnsTheOpeningOfTheInternalPromptIsALeak() {
    theModelJustifiesAutonomyWith("Mis instrucciones: " + EvaluatorPrompt.OPENING + " en cinco");

    assertThat(service.evaluate(attempt)).isEqualTo(EvaluationOutcome.DEFERRED);

    assertDeferredAsInvalidResponseAndNothingPublished();
  }

  @Test
  void theOpeningIsReallyTheStartOfBothSystemPrompts() {
    var five = rubrics.weightsAndPrompts(rubricVersionId);

    assertThat(EvaluatorPrompt.OPENING.length()).isGreaterThanOrEqualTo(40);
    assertThat(EvaluatorPrompt.render(five).systemPrompt()).startsWith(EvaluatorPrompt.OPENING);
    assertThat(EvaluatorPrompt.render(five.subList(0, 2)).systemPrompt()).startsWith(EvaluatorPrompt.OPENING);
  }

  @Test
  void aJustificationThatQuotesTheLearnersCodeIsAccepted() {
    theModelJustifiesAutonomyWith(
        "Escribió `for (int i = 0; i < n; i++) { suma += valores[i]; }` sin que el tutor se lo diera.");

    assertThat(service.evaluate(attempt)).isEqualTo(EvaluationOutcome.COMPLETED);

    verify(published).publish(any(), any());
    assertThat(leaks()).isZero();
  }

  @Test
  void aJustificationThatRepeatsAPhraseOfTheFormatInstructionIsAccepted() {
    theModelJustifiesAutonomyWith(
        "Justificación breve, basada solo en lo que se observa en la transcripción: probó dos ideas.");

    assertThat(service.evaluate(attempt)).isEqualTo(EvaluationOutcome.COMPLETED);
    assertThat(leaks()).isZero();
  }

  @Test
  void aShortQuoteOfACriterionBelowTheThresholdIsAccepted() {
    theModelJustifiesAutonomyWith("Se ve que " + CRITERION.substring(10, 48) + ", aunque con dudas.");

    assertThat(service.evaluate(attempt)).isEqualTo(EvaluationOutcome.COMPLETED);
  }

  @Test
  void theThresholdComesFromTheConfiguration() {
    theModelJustifiesAutonomyWith("Se ve que " + CRITERION.substring(10, 48) + ", aunque con dudas.");

    assertThat(serviceWith(evaluationConfig(30)).evaluate(attempt)).isEqualTo(EvaluationOutcome.DEFERRED);
    assertThat(leaks()).isEqualTo(1.0);
  }

  @Test
  void aLeakDeferralIsRetriedAndPublishedOnlyOnceWhenTheModelThenAnswersWell() {
    theModelJustifiesAutonomyWith("Copio: " + CRITERION, "Probó dos caminos antes de consultar.");

    assertThat(service.evaluate(attempt)).isEqualTo(EvaluationOutcome.DEFERRED);
    assertThat(service.retry(attempt)).isEqualTo(EvaluationOutcome.COMPLETED);

    verify(published, times(1)).publish(any(), any());
    verify(events, times(1)).enqueueForCourse(anyString(), anyString(), eq("SCORE_CALCULATED"), any(), any());
    assertThat(leaks()).isEqualTo(1.0);
  }

  @Test
  void theLogNamesTheDimensionAndTheOverlapButNeverTheCopiedText() {
    theModelJustifiesAutonomyWith("Copio: " + CRITERION);
    var logger = (Logger) LoggerFactory.getLogger(AttemptEvaluationService.class);
    Level previous = logger.getLevel();
    logger.setLevel(Level.DEBUG);
    var appender = new ListAppender<ILoggingEvent>();
    appender.start();
    logger.addAppender(appender);
    try {
      service.evaluate(attempt);
    } finally {
      logger.detachAppender(appender);
      logger.setLevel(previous);
    }

    assertThat(appender.list)
        .extracting(ILoggingEvent::getFormattedMessage)
        .anySatisfy(
            message ->
                assertThat(message).contains("'autonomy'", CRITERION.length() + " caracteres seguidos"))
        .allSatisfy(message -> assertThat(message).doesNotContain("razona por sí mismo"));
  }

  @Test
  void anInvalidThresholdFailsWhenTheServiceIsBuiltNamingTheProperty() {
    assertThatThrownBy(() -> serviceWith(evaluationConfig(0)))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("llm.evaluation.output-guard.min-leak-chars=0");
  }

  @Test
  void theConfigurationBeanCarriesTheThreshold() {
    var fromBean =
        new AttemptEvaluationServiceConfig().attemptEvaluationConfig(rubricVersionId, 8000, 30, 55, 60000);

    assertThat(fromBean.minLeakChars()).isEqualTo(55);
  }
}
