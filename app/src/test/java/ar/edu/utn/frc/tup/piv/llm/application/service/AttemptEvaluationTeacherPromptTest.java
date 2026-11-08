package ar.edu.utn.frc.tup.piv.llm.application.service;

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
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ApprovedEvaluatorPromptPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AttemptEvaluationPublicationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibratedRubricPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.DeferredEvaluationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluationReviewFlagPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorIncidentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorSkillDirectivePort;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ClosedAttempt;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.EvaluationConfig;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.EvaluationOutcome;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.PromptSources;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.DimensionCustomInput;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaEventProducer;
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
import org.springframework.beans.factory.ObjectProvider;

/** Las instrucciones docentes entran al prompt de sistema de la evaluación real,
 * delimitadas como en calibración, solo si la calibración vigente las usó; sin
 * ellas, o con una calibración anterior a ese cambio, nada cambia. */
class AttemptEvaluationTeacherPromptTest {
  private static final EvaluatorSkillDirectives NO_SKILLS =
      new EvaluatorSkillDirectives(mock(EvaluatorSkillDirectivePort.class), false, 500, 2000);
  private static final String APPROVED =
      "Valorá que el alumno justifique cada decisión de diseño antes de escribir código.";
  private final ObjectMapper mapper = new ObjectMapper();
  private final UUID version = UUID.randomUUID();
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
  private final ApprovedEvaluatorPromptPort teacherPrompts =
      mock(ApprovedEvaluatorPromptPort.class);
  private final CalibratedRubricPort calibrated = mock(CalibratedRubricPort.class);
  private final ModelInvocationService models = mock(ModelInvocationService.class);
  private final AttemptEvaluationPublicationPort published =
      mock(AttemptEvaluationPublicationPort.class);
  private final DeferredEvaluationPort deferredQueue = mock(DeferredEvaluationPort.class);
  private final EvaluationOutcomeRecorder outcomes =
      new EvaluationOutcomeRecorder(
          mock(KafkaEventProducer.class),
          deferredQueue,
          mock(EvaluatorIncidentPort.class),
          new EvaluationMetrics(null),
          mock(EvaluationReviewFlagPort.class),
          mock(EvaluationAvailabilityService.class));

  @BeforeEach
  void twoDimensionRubric() {
    when(published.publish(any(PublishedEvaluation.class), any(EvaluationExplanation.class)))
        .thenReturn(Optional.of(UUID.randomUUID()));
    when(rubrics.rubricKindOf(version)).thenReturn("MODULAR_CUSTOM");
    when(rubrics.effectiveDimensions(version))
        .thenReturn(
            List.of(
                new DimensionCustomInput("design", "Diseño", "a", null, BigDecimal.valueOf(60)),
                new DimensionCustomInput("tests", "Testing", "b", null, BigDecimal.valueOf(40))));
    // Por defecto la calibración vigente es la de esta rúbrica y usó las
    // instrucciones docentes; cada prueba cambia lo que necesite.
    calibratedWith(true);
  }

  private void calibratedWith(boolean teacherPrompt) {
    when(calibrated.rubricVersionOf(attempt.challengeId(), attempt.courseCohortId()))
        .thenReturn(Optional.of(version));
    when(calibrated.usesTeacherPrompt(attempt.challengeId(), attempt.courseCohortId()))
        .thenReturn(teacherPrompt);
  }

  private AttemptEvaluationService service(ApprovedEvaluatorPromptPort port) {
    return new AttemptEvaluationService(
        new PromptSources(rubrics, NO_SKILLS, calibrated, port),
        models,
        published,
        mapper,
        new EvaluationConfig(version, Duration.ofSeconds(1), Duration.ofMinutes(30), true, 40),
        outcomes);
  }

  private void modelAnswers(String designJustification) {
    var node = mapper.createObjectNode().put("design", 90).put("tests", 80);
    ObjectNode justification = node.objectNode();
    justification.put("design", designJustification).put("tests", "Pruebas razonables");
    node.set("justification", justification);
    node.put("confidence", 0.8);
    when(models.invoke(eq(ModelFunction.EVALUATOR), anyString(), anyString(), any(), any()))
        .thenReturn(new ModelInvocationResult(node.toString(), "fake", "fake-evaluator-v1"));
  }

  private String sentSystemPrompt() {
    var prompt = ArgumentCaptor.forClass(String.class);
    verify(models).invoke(eq(ModelFunction.EVALUATOR), prompt.capture(), anyString(), any(), any());
    return prompt.getValue();
  }

  /** El prompt de hoy: el servicio armado sin el puerto, como antes del cambio. */
  private String promptWithoutTeacher() {
    var baselineModels = mock(ModelInvocationService.class);
    when(baselineModels.invoke(any(), anyString(), anyString(), any(), any()))
        .thenThrow(new IllegalStateException("caído"));
    new AttemptEvaluationService(
            new PromptSources(rubrics, NO_SKILLS),
            baselineModels,
            mock(AttemptEvaluationPublicationPort.class),
            mapper,
            new EvaluationConfig(version, Duration.ofSeconds(1), Duration.ofMinutes(30), true, 40),
            outcomes)
        .evaluate(attempt);
    var prompt = ArgumentCaptor.forClass(String.class);
    verify(baselineModels).invoke(any(), prompt.capture(), anyString(), any(), any());
    return prompt.getValue();
  }

  @Test
  void anApprovedPromptGoesDelimitedIntoTheSystemPromptThatIsPersisted() {
    when(teacherPrompts.approvedPromptOf(version)).thenReturn(Optional.of(APPROVED));
    String baseline = promptWithoutTeacher();
    modelAnswers("Buen diseño del alumno");

    var outcome = service(teacherPrompts).evaluate(attempt);

    assertThat(outcome).isEqualTo(EvaluationOutcome.COMPLETED);
    String sent = sentSystemPrompt();
    assertThat(sent).contains("\nINSTRUCCIONES DOCENTE:\n" + APPROVED + "\n");
    assertThat(sent).isNotEqualTo(baseline);
    var row = ArgumentCaptor.forClass(PublishedEvaluation.class);
    var explanation = ArgumentCaptor.forClass(EvaluationExplanation.class);
    verify(published).publish(row.capture(), explanation.capture());
    assertThat(explanation.getValue().effectivePrompt()).isEqualTo(sent);
    assertThat(row.getValue().versions().promptVersion())
        .isEqualTo(EvaluatorTranscriptScreen.sha256(sent));
  }

  @Test
  void theTeacherSectionGoesBetweenTheRubricAndTheOutputFormat() {
    when(teacherPrompts.approvedPromptOf(version)).thenReturn(Optional.of(APPROVED));
    modelAnswers("Buen diseño del alumno");

    service(teacherPrompts).evaluate(attempt);

    String sent = sentSystemPrompt();
    assertThat(sent.indexOf("- design")).isLessThan(sent.indexOf("INSTRUCCIONES DOCENTE"));
    assertThat(sent.indexOf("INSTRUCCIONES DOCENTE"))
        .isLessThan(sent.indexOf("\"" + ExplainedEvaluatorPrompt.JUSTIFICATION + "\""));
  }

  @Test
  void withoutAnApprovedPromptTheSystemPromptIsIdenticalToToday() {
    when(teacherPrompts.approvedPromptOf(version)).thenReturn(Optional.empty());
    String baseline = promptWithoutTeacher();
    modelAnswers("Buen diseño del alumno");

    service(teacherPrompts).evaluate(attempt);

    assertThat(sentSystemPrompt()).isEqualTo(baseline).doesNotContain("INSTRUCCIONES DOCENTE");
    verify(teacherPrompts).approvedPromptOf(version);
  }

  @Test
  void aCalibrationDoneWithoutTheTeacherPromptIsGradedWithoutIt() {
    when(teacherPrompts.approvedPromptOf(version)).thenReturn(Optional.of(APPROVED));
    calibratedWith(false);
    modelAnswers("Buen diseño del alumno");

    var outcome = service(teacherPrompts).evaluate(attempt);

    assertThat(outcome).isEqualTo(EvaluationOutcome.COMPLETED);
    assertThat(sentSystemPrompt()).doesNotContain("INSTRUCCIONES DOCENTE", APPROVED);
    verify(teacherPrompts, never()).approvedPromptOf(any());
  }

  @Test
  void withoutAVigentCalibrationTheInstitutionalRubricGetsNoTeacherPrompt() {
    when(teacherPrompts.approvedPromptOf(version)).thenReturn(Optional.of(APPROVED));
    when(calibrated.rubricVersionOf(attempt.challengeId(), attempt.courseCohortId()))
        .thenReturn(Optional.empty());
    modelAnswers("Buen diseño del alumno");

    var outcome = service(teacherPrompts).evaluate(attempt);

    assertThat(outcome).isEqualTo(EvaluationOutcome.COMPLETED);
    assertThat(sentSystemPrompt()).doesNotContain("INSTRUCCIONES DOCENTE", APPROVED);
    verify(teacherPrompts, never()).approvedPromptOf(any());
  }

  @Test
  void whenTheCalibratedRubricIsReplacedByTheInstitutionalOneNoTeacherPromptIsUsed() {
    UUID institutional = UUID.randomUUID();
    when(rubrics.rubricKindOf(version)).thenReturn("MODULAR_CUSTOM");
    var choice = new EvaluationRubricChoice(rubrics);

    // Modulares apagadas: la calibrada cae en la institucional, que no se calibró.
    var chosen = choice.choose(attempt, calibrated, institutional, false);

    assertThat(chosen.version()).isEqualTo(institutional);
    assertThat(choice.usesTeacherPrompt(attempt, calibrated, chosen)).isFalse();
    var fromCalibration = choice.choose(attempt, calibrated, institutional, true);
    assertThat(fromCalibration.version()).isEqualTo(version);
    assertThat(choice.usesTeacherPrompt(attempt, calibrated, fromCalibration)).isTrue();
    assertThat(choice.usesTeacherPrompt(attempt, null, fromCalibration)).isFalse();
  }

  @Test
  void aJustificationThatCopiesTheApprovedPromptIsRejected() {
    when(teacherPrompts.approvedPromptOf(version)).thenReturn(Optional.of(APPROVED));
    modelAnswers("Según la consigna: " + APPROVED);

    var outcome = service(teacherPrompts).evaluate(attempt);

    assertThat(outcome).isEqualTo(EvaluationOutcome.DEFERRED);
    verify(deferredQueue).enqueue(any(), eq("INVALID_MODEL_RESPONSE"), any());
    verify(published, never()).publish(any(), any());
  }

  @Test
  void ifTheApprovedPromptCannotBeReadTheAttemptIsDeferredWithoutCallingTheModel() {
    when(teacherPrompts.approvedPromptOf(version)).thenThrow(new IllegalStateException("db"));

    var outcome = service(teacherPrompts).evaluate(attempt);

    assertThat(outcome).isEqualTo(EvaluationOutcome.DEFERRED);
    verify(deferredQueue).enqueue(any(), eq("RUBRIC_UNAVAILABLE"), any());
    verify(models, never()).invoke(any(), anyString(), anyString(), any(), any());
  }

  @Test
  @SuppressWarnings("unchecked")
  void withTheFlagOffThereIsNoPortAndNothingIsRead() {
    ObjectProvider<ApprovedEvaluatorPromptPort> absent = mock(ObjectProvider.class);
    var sources =
        new AttemptEvaluationServiceConfig()
            .attemptEvaluationPromptSources(
                rubrics, NO_SKILLS, mock(CalibratedRubricPort.class), false, absent);

    assertThat(sources.teacherPrompts()).isNull();
    modelAnswers("Buen diseño del alumno");
    new AttemptEvaluationService(
            sources,
            models,
            published,
            mapper,
            new EvaluationConfig(version, Duration.ofSeconds(1), Duration.ofMinutes(30), true, 40),
            outcomes)
        .evaluate(attempt);
    assertThat(sentSystemPrompt()).doesNotContain("INSTRUCCIONES DOCENTE");
    verify(teacherPrompts, never()).approvedPromptOf(any());
  }

  @Test
  @SuppressWarnings("unchecked")
  void withTheFlagOnTheConfiguredPortIsUsed() {
    ObjectProvider<ApprovedEvaluatorPromptPort> present = mock(ObjectProvider.class);
    when(present.getIfAvailable()).thenReturn(teacherPrompts);

    var sources =
        new AttemptEvaluationServiceConfig()
            .attemptEvaluationPromptSources(
                rubrics, NO_SKILLS, mock(CalibratedRubricPort.class), false, present);

    assertThat(sources.teacherPrompts()).isSameAs(teacherPrompts);
    assertThat(sources.calibrated()).isNull();
  }

  @Test
  void aBlankPromptAddsNoSection() {
    assertThat(ExplainedEvaluatorPrompt.teacherSection(null)).isEmpty();
    assertThat(ExplainedEvaluatorPrompt.teacherSection("  ")).isEmpty();
    assertThat(ExplainedEvaluatorPrompt.teacherSection("x"))
        .isEqualTo("\nINSTRUCCIONES DOCENTE:\nx\n");
  }
}
