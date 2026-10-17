package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.DeferredEvaluationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorIncidentPort;
import ar.edu.utn.frc.tup.piv.llm.application.model.EvaluatorSkillDirective;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorSkillDirectivePort;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.PublishedEvaluationRepository;
import ar.edu.utn.frc.tup.piv.llm.application.model.EvaluationExplanation;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.RubricVersionRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluationReviewFlagPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AttemptEvaluationPublicationPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ClosedAttempt;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.EvaluationConfig;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.EvaluationOutcome;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.PromptSources;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.DimensionInput;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Dimension;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaEventProducer;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataAccessResourceFailureException;

/** Las skills activas del curso entran en el prompt de la evaluación de
 * intentos reales (US #7638 CA4, tarea #7641). */
class AttemptEvaluationSkillsTest {
  private static final String INSTRUCTION =
      "Analiza la claridad de nombres, descomposición de métodos y ausencia de duplicaciones.";
  private static final String FORMAT_START = "\nAdemás de esas claves de puntaje";

  private final ObjectMapper mapper = new ObjectMapper();
  private final UUID rubricVersionId = UUID.randomUUID();
  private final RubricVersionRepository rubrics = mock(RubricVersionRepository.class);
  private final EvaluatorSkillDirectivePort skills = mock(EvaluatorSkillDirectivePort.class);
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
  private final ClosedAttempt attempt =
      new ClosedAttempt(
          UUID.randomUUID(),
          UUID.randomUUID(),
          UUID.randomUUID(),
          UUID.randomUUID(),
          mapper
              .createArrayNode()
              .add(mapper.createObjectNode().put("role", "student").put("content", "no entiendo")));

  private AttemptEvaluationService service(boolean skillsEnabled) {
    return new AttemptEvaluationService(
        new PromptSources(rubrics, new EvaluatorSkillDirectives(skills, skillsEnabled, 500, 2000)),
        models,
        published,
        mapper,
        new EvaluationConfig(rubricVersionId, Duration.ofSeconds(1), Duration.ofMinutes(30), true, 40),
        outcomes);
  }

  @BeforeEach
  void aFiveDimensionRubricAndAModelThatAnswers() {
    when(rubrics.weightsAndPrompts(rubricVersionId))
        .thenReturn(
            Arrays.stream(Dimension.values())
                .map(d -> new DimensionInput(d, d.name(), "criterio corto", null, BigDecimal.valueOf(20)))
                .toList());
    when(published.publish(
        any(ar.edu.utn.frc.tup.piv.llm.application.model.PublishedEvaluation.class),
        any(EvaluationExplanation.class))).thenReturn(Optional.of(UUID.randomUUID()));
    theModelJustifiesAutonomyWith("Se observa en los mensajes.");
  }

  private void theModelJustifiesAutonomyWith(String justification) {
    ObjectNode reply = mapper.createObjectNode();
    ObjectNode texts = mapper.createObjectNode();
    for (Dimension d : Dimension.values()) {
      String key = d.name().toLowerCase(Locale.ROOT);
      reply.put(key, 70);
      texts.put(key, d == Dimension.AUTONOMY ? justification : "Se observa en los mensajes.");
    }
    reply.set("justification", texts);
    reply.put("confidence", 0.8);
    when(models.invoke(eq(ModelFunction.EVALUATOR), anyString(), anyString(), any(), any()))
        .thenReturn(new ModelInvocationResult(reply.toString(), "fake", "fake-evaluator-v1"));
  }

  private void theCourseHas(EvaluatorSkillDirective... active) {
    when(skills.findActiveDirectives(attempt.courseCohortId())).thenReturn(List.of(active));
  }

  private static EvaluatorSkillDirective codeQuality() {
    return new EvaluatorSkillDirective(
        "code_quality", "Revisor de Calidad de Código", INSTRUCTION);
  }

  private String systemPromptSentBy(AttemptEvaluationService service) {
    service.evaluate(attempt);
    var prompt = ArgumentCaptor.forClass(String.class);
    verify(models).invoke(eq(ModelFunction.EVALUATOR), prompt.capture(), anyString(), any(), any());
    return prompt.getValue();
  }

  @Test
  void theActiveSkillsOfTheCourseEnterTheSystemPromptBeforeTheFormatInstruction() {
    theCourseHas(codeQuality());

    String prompt = systemPromptSentBy(service(true));

    String section =
        EvaluatorSkillDirectives.HEADING + "- [Revisor de Calidad de Código]: " + INSTRUCTION + "\n";
    assertThat(prompt).contains(section);
    assertThat(prompt.indexOf(section)).isLessThan(prompt.indexOf(FORMAT_START));
    assertThat(prompt.replace(section, ""))
        .isEqualTo(ExplainedEvaluatorPrompt.render(effectiveDimensions()).systemPrompt());
    verify(skills).findActiveDirectives(attempt.courseCohortId());
  }

  @Test
  void withTheSwitchOffThePromptIsExactlyTheOneWithoutSkills() {
    theCourseHas(codeQuality());

    String prompt = systemPromptSentBy(service(false));

    assertThat(prompt).isEqualTo(ExplainedEvaluatorPrompt.render(effectiveDimensions()).systemPrompt());
    verify(skills, never()).findActiveDirectives(any());
  }

  @Test
  void aCourseWithoutActiveSkillsKeepsThePromptExactlyTheSame() {
    theCourseHas();

    assertThat(systemPromptSentBy(service(true)))
        .isEqualTo(ExplainedEvaluatorPrompt.render(effectiveDimensions()).systemPrompt());
  }

  @Test
  void theToolTypeOfASkillIsNotSentToTheModel() {
    theCourseHas(codeQuality());

    assertThat(systemPromptSentBy(service(true))).doesNotContain("STATIC_ANALYSIS");
  }

  @Test
  void theStoredPromptOfTheEvaluationIncludesTheSkillsItWasScoredWith() {
    theCourseHas(codeQuality());

    service(true).evaluate(attempt);

    var explanation = ArgumentCaptor.forClass(EvaluationExplanation.class);
    verify(published).publish(any(), explanation.capture());
    assertThat(explanation.getValue().effectivePrompt()).contains(INSTRUCTION);
  }

  @Test
  void aJustificationThatCopiesASkillDirectiveIsALeakAndTheAttemptIsDeferred() {
    theCourseHas(codeQuality());
    theModelJustifiesAutonomyWith("Según mis pautas: " + INSTRUCTION);

    assertThat(service(true).evaluate(attempt)).isEqualTo(EvaluationOutcome.DEFERRED);

    verify(published, never()).publish(
        any(ar.edu.utn.frc.tup.piv.llm.application.model.PublishedEvaluation.class),
        any(EvaluationExplanation.class));
    assertThat(registry.find(EvaluationMetrics.JUSTIFICATION_LEAKS_COUNTER).counter().count())
        .isEqualTo(1.0);
  }

  @Test
  void aFailureReadingTheSkillsDoesNotStopTheEvaluation() {
    when(skills.findActiveDirectives(any()))
        .thenThrow(new DataAccessResourceFailureException("base caída"));

    assertThat(service(true).evaluate(attempt)).isEqualTo(EvaluationOutcome.COMPLETED);
    verify(published).publish(
        any(ar.edu.utn.frc.tup.piv.llm.application.model.PublishedEvaluation.class),
        any(EvaluationExplanation.class));
  }

  private List<EffectiveRubricResolver.EffectiveDimension> effectiveDimensions() {
    return Arrays.stream(Dimension.values())
        .map(d -> new EffectiveRubricResolver.EffectiveDimension(
            d.name().toLowerCase(Locale.ROOT),
            d.name(),
            "criterio corto",
            null,
            BigDecimal.valueOf(20),
            EffectiveRubricResolver.EffectiveDimension.Origin.INSTITUTIONAL))
        .toList();
  }
}
