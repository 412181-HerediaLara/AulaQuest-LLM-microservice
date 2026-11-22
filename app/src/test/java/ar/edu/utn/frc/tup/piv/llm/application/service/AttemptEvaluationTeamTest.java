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
import ar.edu.utn.frc.tup.piv.llm.application.CalibrationInferencePolicy;
import ar.edu.utn.frc.tup.piv.llm.application.EvaluationProfile;
import ar.edu.utn.frc.tup.piv.llm.application.model.EvaluationExplanation;
import ar.edu.utn.frc.tup.piv.llm.application.model.PublishedEvaluation;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationRepetitionProperties;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AttemptEvaluationPublicationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibratedRubricPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibratedRubricPort.GoverningCalibration;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluatorRulesPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluatorRulesPort.FrozenRule;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.DeferredEvaluationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluationDoubtPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluationReviewFlagPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluatorIncidentPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ClosedAttempt;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.EvaluationConfig;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.EvaluationOutcome;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.PromptSources;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ScoreDeferred;
import ar.edu.utn.frc.tup.piv.llm.application.service.AttemptEvaluationService.ScoreUnderReview;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.DimensionCustomInput;
import ar.edu.utn.frc.tup.piv.llm.application.service.team.EvaluationTeamRunner;
import ar.edu.utn.frc.tup.piv.llm.application.service.team.TeamEvaluationException;
import ar.edu.utn.frc.tup.piv.llm.application.service.team.TeamResult;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.DoubtTeamEvidence;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.EvaluationDoubt;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.EvaluationDoubtState;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.ArbiterRule;
import ar.edu.utn.frc.tup.piv.llm.domain.scoring.StagedScoringRule;
import ar.edu.utn.frc.tup.piv.llm.domain.scoring.StagedScoringRule.Repetition;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaEventProducer;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.KafkaTopics;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** El evaluador de intentos con el equipo: el perfil que viaja con la calibración, la retención de la nota
 * dudosa (R2), la calibración que gobernó y los fallos que difieren la evaluación. */
class AttemptEvaluationTeamTest {
  private static final UUID RUN = UUID.randomUUID();
  private static final UUID ORGANIZATION = UUID.randomUUID();
  private static final Duration TIMEOUT = Duration.ofSeconds(90);

  private final ObjectMapper mapper = new ObjectMapper();
  private final UUID calibratedVersion = UUID.randomUUID();
  private final UUID configuredVersion = UUID.randomUUID();
  private final RubricVersionRepository rubrics = mock(RubricVersionRepository.class);
  private final CalibratedRubricPort calibrated = mock(CalibratedRubricPort.class);
  private final EvaluatorSkillDirectives skills = mock(EvaluatorSkillDirectives.class);
  private final ModelInvocationService models = mock(ModelInvocationService.class);
  private final KafkaEventProducer events = mock(KafkaEventProducer.class);
  private final AttemptEvaluationPublicationPort published = mock(AttemptEvaluationPublicationPort.class);
  private final DeferredEvaluationPort deferredQueue = mock(DeferredEvaluationPort.class);
  private final EvaluationDoubtPort doubts = mock(EvaluationDoubtPort.class);
  private final EvaluationTeamRunner runner = mock(EvaluationTeamRunner.class);
  private final CourseEvaluatorRulesPort rules = mock(CourseEvaluatorRulesPort.class);
  private final OrganizationScopeContext organizations = new OrganizationScopeContext();
  private OrganizationScopeContext.Binding binding;
  private final UUID evaluationId = UUID.randomUUID();
  private final Instant closedAt = Instant.now().minus(Duration.ofHours(1));
  private final ClosedAttempt attempt = new ClosedAttempt(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
      UUID.randomUUID(),
      mapper.createArrayNode().add(mapper.createObjectNode().put("role", "user").put("content", "dudas")),
      closedAt);

  private final EvaluationOutcomeRecorder outcomes = new EvaluationOutcomeRecorder(events, deferredQueue,
      mock(EvaluatorIncidentPort.class), new EvaluationMetrics(null), mock(EvaluationReviewFlagPort.class),
      mock(EvaluationAvailabilityService.class));

  @BeforeEach
  void stubs() {
    binding = organizations.bindOrganization(ORGANIZATION);
    when(published.publish(any(PublishedEvaluation.class), any(EvaluationExplanation.class)))
        .thenReturn(Optional.of(evaluationId));
    when(doubts.insert(any(EvaluationDoubt.class))).thenReturn(true);
    when(rubrics.rubricKindOf(calibratedVersion)).thenReturn("MODULAR_CUSTOM");
    when(rubrics.effectiveDimensions(calibratedVersion)).thenReturn(List.of(
        new DimensionCustomInput("design", "Diseño", "El alumno justifica su diseño", null, BigDecimal.valueOf(60)),
        new DimensionCustomInput("tests", "Testing", "El alumno prueba lo que escribe", null, BigDecimal.valueOf(40))));
    when(skills.resolve(any(), any())).thenReturn(EvaluatorSkillDirectives.Resolved.NONE);
    when(calibrated.governingOf(any(), any())).thenReturn(Optional.of(governing(null)));
  }

  @AfterEach
  void unbind() {
    binding.close();
  }

  private static GoverningCalibration governing(EvaluationProfile profile) {
    return new GoverningCalibration(UUID.randomUUID(), RUN, false, profile);
  }

  private ReviewHoldPolicy holdPolicy = new ReviewHoldPolicy(Duration.ofHours(20), Duration.ofHours(1),
      Duration.ofHours(1), Duration.ofHours(24), "");

  private AttemptEvaluationService service() {
    var policy = new CalibrationInferencePolicy(new CalibrationRepetitionProperties(5));
    var flow = new EvaluationTeamFlow(runner, policy, doubts, holdPolicy, organizations);
    flow.setRules(rules);
    var service = new AttemptEvaluationService(new PromptSources(rubrics, skills, calibrated), models, published,
        mapper, new EvaluationConfig(configuredVersion, TIMEOUT, Duration.ofMinutes(30), 40), outcomes, null);
    service.setTeam(flow);
    return service;
  }

  private void governedBy(GoverningCalibration run) {
    var withVersion = new GoverningCalibration(calibratedVersion, run.calibrationRunId(), run.teacherPrompt(),
        run.profile());
    when(calibrated.governingOf(any(), any())).thenReturn(Optional.of(withVersion));
  }

  private static TeamResult.Explanation explanation() {
    return new TeamResult.Explanation(Map.of("design", "Turno 0: «a»", "tests", "Turno 0: «b»"),
        new BigDecimal("0.50"));
  }

  private static TeamResult firm() {
    return new TeamResult(Map.of("design", 80, "tests", 70), 76, explanation(),
        new ModelInvocationResult("{}", "fake", "fake-evaluator-v1"), null, List.of());
  }

  private static TeamResult doubtful() {
    var side = new DoubtTeamEvidence.Side("medium", 70, "cita");
    var evidence = new DoubtTeamEvidence(Map.of("design", new DoubtTeamEvidence.Dimension(side, side,
        new DoubtTeamEvidence.Arbiter("DOUBT", null, "no hay regla")),
        "tests", new DoubtTeamEvidence.Dimension(side, side, null)));
    var doubt = new TeamResult.Doubt(List.of(new Repetition(Map.of("design", 70, "tests", 70), 70),
        new Repetition(Map.of("design", 72, "tests", 70), 71)), List.of("design"), evidence);
    return new TeamResult(Map.of("design", 70, "tests", 70), 70, explanation(),
        new ModelInvocationResult("{}", "fake", "fake-evaluator-v1"), doubt, List.of());
  }

  private EvaluationTeamRunner.Request requestSent() {
    var captor = ArgumentCaptor.forClass(EvaluationTeamRunner.Request.class);
    verify(runner).evaluate(captor.capture());
    return captor.getValue();
  }

  @Test
  void theProfileOfTheGoverningRunIsTheOneThatRunsTheTeam() {
    var certified = new EvaluationProfile("low", 2048, Duration.ofSeconds(40), false, 9L,
        new StagedScoringRule(3, 4, 5, 6, 7));
    governedBy(governing(certified));
    when(runner.evaluate(any())).thenReturn(firm());

    assertThat(service().evaluate(attempt)).isEqualTo(EvaluationOutcome.COMPLETED);

    assertThat(requestSent().profile()).isEqualTo(certified);
  }

  @Test
  void aRunFromBeforeTheProfileRunsTheTeamWithTheLegacyProfile() {
    governedBy(governing(null));
    when(runner.evaluate(any())).thenReturn(firm());

    service().evaluate(attempt);

    assertThat(requestSent().profile()).isEqualTo(EvaluationProfile.legacy(TIMEOUT));
  }

  @Test
  void withoutACalibrationTheTeamRunsWithTheDefaultProfileOfTheConfiguration() {
    when(calibrated.governingOf(any(), any())).thenReturn(Optional.empty());
    when(rubrics.rubricKindOf(configuredVersion)).thenReturn("MODULAR_CUSTOM");
    var dimensions = rubrics.effectiveDimensions(calibratedVersion);
    when(rubrics.effectiveDimensions(configuredVersion)).thenReturn(dimensions);
    when(runner.evaluate(any())).thenReturn(firm());

    service().evaluate(attempt);

    assertThat(requestSent().profile())
        .isEqualTo(new CalibrationInferencePolicy(new CalibrationRepetitionProperties(5)).defaultProfile());
  }

  @Test
  void theArbiterGetsTheRulesOfTheRubricAndOfTheSkills() {
    governedBy(governing(null));
    when(skills.resolve(any(), any())).thenReturn(
        new EvaluatorSkillDirectives.Resolved("\nSKILLS\n", List.of("Ante la duda, el nivel inferior.")));
    when(runner.evaluate(any())).thenReturn(firm());

    service().evaluate(attempt);

    List<ArbiterRule> rules = requestSent().rules();
    assertThat(rules).extracting(ArbiterRule::id)
        .containsExactly("rubric:design", "rubric:tests", "skill:1");
    assertThat(rules.get(0).dimension()).isEqualTo("design");
    assertThat(rules.get(2).dimension()).isNull();
    assertThat(requestSent().rubric().systemPrompt()).contains("SKILLS").contains("team-1.0");
  }

  @Test
  void theTeacherRulesOfTheFrozenSnapshotReachThePromptAndTheArbiterWithCitableIds() {
    governedBy(governing(null));
    var rule = new FrozenRule(UUID.randomUUID(), "design", "Si el alumno justifica el diseño con un caso, vale el nivel alto.");
    when(rules.frozenRulesFor(RUN, attempt.courseCohortId())).thenReturn(List.of(rule));
    when(runner.evaluate(any())).thenReturn(firm());

    service().evaluate(attempt);

    var sent = requestSent();
    assertThat(sent.rubric().systemPrompt()).contains("REGLAS DEL DOCENTE")
        .contains("[docente:" + rule.id() + "] (design) Si el alumno justifica el diseño");
    assertThat(sent.rules()).extracting(ArbiterRule::id)
        .containsExactly("rubric:design", "rubric:tests", "docente:" + rule.id());
    assertThat(sent.rules().get(2).dimension()).isEqualTo("design");
    verify(rules).frozenRulesFor(RUN, attempt.courseCohortId());
  }

  @Test
  void withoutRulesInTheSnapshotThePromptHasNoTeacherRulesSection() {
    governedBy(governing(null));
    when(rules.frozenRulesFor(RUN, attempt.courseCohortId())).thenReturn(List.of());
    when(runner.evaluate(any())).thenReturn(firm());

    service().evaluate(attempt);

    assertThat(requestSent().rubric().systemPrompt()).doesNotContain("REGLAS DEL DOCENTE");
  }

  @Test
  void withoutACalibrationNoRulesAreRead() {
    when(calibrated.governingOf(any(), any())).thenReturn(Optional.empty());
    when(rubrics.rubricKindOf(configuredVersion)).thenReturn("MODULAR_CUSTOM");
    var dimensions = rubrics.effectiveDimensions(calibratedVersion);
    when(rubrics.effectiveDimensions(configuredVersion)).thenReturn(dimensions);
    when(runner.evaluate(any())).thenReturn(firm());

    service().evaluate(attempt);

    verify(rules, never()).frozenRulesFor(any(), any());
  }

  @Test
  void theTeamAlsoReceivesTheDefaultProfileForACallThatIsNotTheCertifiedModel() {
    governedBy(governing(null));
    when(runner.evaluate(any())).thenReturn(firm());

    service().evaluate(attempt);

    assertThat(requestSent().defaultProfile())
        .isEqualTo(new CalibrationInferencePolicy(new CalibrationRepetitionProperties(5)).defaultProfile());
  }

  @Test
  void aRetainedNoteAlsoFreezesTheCalibrationOfTheChallengeOnTheFirstGradedAttempt() {
    governedBy(governing(null));
    when(calibrated.freezeOnFirstGradedAttempt(any(), any(), any(), any())).thenReturn(true);
    when(runner.evaluate(any())).thenReturn(doubtful());

    service().evaluate(attempt);

    verify(events).enqueueForCourse(any(), anyString(), eq("SCORE_UNDER_REVIEW"), any(), any());
    verify(calibrated).freezeOnFirstGradedAttempt(attempt.courseCohortId(), attempt.challengeId(),
        attempt.attemptId(), RUN);
  }

  @Test
  void theEvaluationIsPublishedWithTheCalibrationRunThatGovernedIt() {
    governedBy(governing(null));
    when(runner.evaluate(any())).thenReturn(firm());

    service().evaluate(attempt);

    var captor = ArgumentCaptor.forClass(PublishedEvaluation.class);
    verify(published).publish(captor.capture(), any(EvaluationExplanation.class));
    assertThat(captor.getValue().versions().calibrationRunId()).isEqualTo(RUN);
    assertThat(captor.getValue().score()).isEqualTo(76);
  }

  @Test
  void aFirmNotePublishesScoreCalculatedAndRecordsNoDoubt() {
    governedBy(governing(null));
    when(runner.evaluate(any())).thenReturn(firm());

    service().evaluate(attempt);

    verify(events).enqueueForCourse(eq(KafkaTopics.LLM_EVENTS), eq(attempt.attemptId().toString()),
        eq("SCORE_CALCULATED"), any(), eq(attempt.courseCohortId()));
    verify(doubts, never()).insert(any());
  }

  @Test
  void aDoubtfulNoteRetainsItRecordsTheDoubtAndEnqueuesScoreUnderReviewInsteadOfTheScore() {
    governedBy(governing(null));
    when(runner.evaluate(any())).thenReturn(doubtful());

    assertThat(service().evaluate(attempt)).isEqualTo(EvaluationOutcome.COMPLETED);

    var doubt = ArgumentCaptor.forClass(EvaluationDoubt.class);
    verify(doubts).insert(doubt.capture());
    assertThat(doubt.getValue().state()).isEqualTo(EvaluationDoubtState.UNDER_REVIEW);
    assertThat(doubt.getValue().evaluationId()).isEqualTo(evaluationId);
    assertThat(doubt.getValue().releaseDueAt())
        .isEqualTo(closedAt.plus(Duration.ofHours(20)).truncatedTo(java.time.temporal.ChronoUnit.MICROS));
    assertThat(doubt.getValue().scope().organizationId()).isEqualTo(ORGANIZATION);
    assertThat(doubt.getValue().scope().calibrationRunId()).isEqualTo(RUN);
    assertThat(doubt.getValue().scope().challengeId()).isEqualTo(attempt.challengeId());
    assertThat(doubt.getValue().repetitions()).hasSize(2);
    assertThat(doubt.getValue().disagreeingDimensions()).containsExactly("design");
    assertThat(doubt.getValue().team().dimensions().get("design").arbiter().decision()).isEqualTo("DOUBT");

    var payload = ArgumentCaptor.forClass(Object.class);
    verify(events).enqueueForCourse(eq(KafkaTopics.LLM_EVENTS), eq(attempt.attemptId().toString()),
        eq("SCORE_UNDER_REVIEW"), payload.capture(), eq(attempt.courseCohortId()));
    assertThat(payload.getValue()).isEqualTo(new ScoreUnderReview(attempt.attemptId(), attempt.courseCohortId(),
        attempt.learnerId(), attempt.challengeId(),
        closedAt.plus(Duration.ofHours(20)).truncatedTo(java.time.temporal.ChronoUnit.MICROS).toString()));
    assertThat(((ScoreUnderReview) payload.getValue()).reviewDueAt()).endsWith("Z");
    verify(events, never()).enqueueForCourse(any(), anyString(), eq("SCORE_CALCULATED"), any(), any());
  }

  @Test
  void withoutMarginTheDoubtIsNotHeldAndTheScoreIsPublishedAnyway() {
    governedBy(governing(null));
    when(runner.evaluate(any())).thenReturn(doubtful());
    var late = new ClosedAttempt(attempt.attemptId(), attempt.courseCohortId(), attempt.learnerId(),
        attempt.challengeId(), attempt.transcript(), Instant.now().minus(Duration.ofHours(21)));

    service().evaluate(late);

    var doubt = ArgumentCaptor.forClass(EvaluationDoubt.class);
    verify(doubts).insert(doubt.capture());
    assertThat(doubt.getValue().state()).isEqualTo(EvaluationDoubtState.NOT_HELD);
    verify(events).enqueueForCourse(eq(KafkaTopics.LLM_EVENTS), anyString(), eq("SCORE_CALCULATED"), any(), any());
    verify(events, never()).enqueueForCourse(any(), anyString(), eq("SCORE_UNDER_REVIEW"), any(), any());
  }

  @Test
  void aRetriedAttemptWithoutCloseTimeUsesTheMomentItWasFirstDeferred() {
    governedBy(governing(null));
    when(runner.evaluate(any())).thenReturn(doubtful());
    when(deferredQueue.deferredSince(attempt.attemptId())).thenReturn(Optional.of(Instant.now().minus(Duration.ofHours(25))));
    var retried = new ClosedAttempt(attempt.attemptId(), attempt.courseCohortId(), attempt.learnerId(),
        attempt.challengeId(), attempt.transcript());

    service().evaluate(retried);

    var doubt = ArgumentCaptor.forClass(EvaluationDoubt.class);
    verify(doubts).insert(doubt.capture());
    assertThat(doubt.getValue().state()).isEqualTo(EvaluationDoubtState.NOT_HELD);
  }

  @Test
  void anAttemptWithoutAnyCloseTimeIsNotHeldAndTheScoreIsPublished() {
    governedBy(governing(null));
    when(runner.evaluate(any())).thenReturn(doubtful());
    var unknown = new ClosedAttempt(attempt.attemptId(), attempt.courseCohortId(), attempt.learnerId(),
        attempt.challengeId(), attempt.transcript());

    service().evaluate(unknown);

    var doubt = ArgumentCaptor.forClass(EvaluationDoubt.class);
    verify(doubts).insert(doubt.capture());
    assertThat(doubt.getValue().state()).isEqualTo(EvaluationDoubtState.NOT_HELD);
    verify(events).enqueueForCourse(eq(KafkaTopics.LLM_EVENTS), anyString(), eq("SCORE_CALCULATED"), any(), any());
    verify(events, never()).enqueueForCourse(any(), anyString(), eq("SCORE_UNDER_REVIEW"), any(), any());
  }

  @Test
  void theHoldFollowsTheMotorDeadlineOfTheOrganizationMinusTheMargin() {
    holdPolicy = new ReviewHoldPolicy(Duration.ofHours(20), Duration.ofHours(1), Duration.ofHours(1),
        Duration.ofHours(24), ORGANIZATION + "=PT10H");
    governedBy(governing(null));
    when(runner.evaluate(any())).thenReturn(doubtful());

    service().evaluate(attempt);

    var doubt = ArgumentCaptor.forClass(EvaluationDoubt.class);
    verify(doubts).insert(doubt.capture());
    assertThat(doubt.getValue().releaseDueAt())
        .isEqualTo(closedAt.plus(Duration.ofHours(9)).truncatedTo(java.time.temporal.ChronoUnit.MICROS));
  }

  @Test
  void ifTheTeamCannotAnswerAtAllTheEvaluationIsDeferredAsUnavailable() {
    governedBy(governing(null));
    when(runner.evaluate(any())).thenThrow(new TeamEvaluationException(
        TeamEvaluationException.Kind.UNAVAILABLE, "sin modelo", new IllegalStateException()));

    assertThat(service().evaluate(attempt)).isEqualTo(EvaluationOutcome.DEFERRED);

    var payload = ArgumentCaptor.forClass(Object.class);
    verify(events).enqueueForCourse(any(), anyString(), eq("SCORE_DEFERRED"), payload.capture(), any());
    assertThat(((ScoreDeferred) payload.getValue()).reason()).isEqualTo("MODEL_UNAVAILABLE");
    verify(published, never()).publish(any(), any());
  }

  @Test
  void ifNoResponseOfAIsValidTheEvaluationIsDeferredAsInvalid() {
    governedBy(governing(null));
    when(runner.evaluate(any())).thenThrow(new TeamEvaluationException(
        TeamEvaluationException.Kind.INVALID_RESPONSE, "sin cita", new IllegalStateException()));

    assertThat(service().evaluate(attempt)).isEqualTo(EvaluationOutcome.DEFERRED);

    var payload = ArgumentCaptor.forClass(Object.class);
    verify(events).enqueueForCourse(any(), anyString(), eq("SCORE_DEFERRED"), payload.capture(), any());
    assertThat(((ScoreDeferred) payload.getValue()).reason()).isEqualTo("INVALID_MODEL_RESPONSE");
  }

  @Test
  void aJustificationThatCopiesTheRubricIsNotPublishedAndTheEvaluationIsDeferred() {
    governedBy(governing(null));
    String criterion = "El alumno justifica cada decision de diseño con una razon concreta y verificable";
    when(rubrics.effectiveDimensions(calibratedVersion)).thenReturn(List.of(
        new DimensionCustomInput("design", "Diseño", criterion, null, BigDecimal.valueOf(60)),
        new DimensionCustomInput("tests", "Testing", "El alumno prueba lo que escribe", null, BigDecimal.valueOf(40))));
    var leaking = new TeamResult(Map.of("design", 80, "tests", 70), 76,
        new TeamResult.Explanation(Map.of("design", "Turno 0: «" + criterion + "»", "tests", "ok"),
            new BigDecimal("0.50")),
        new ModelInvocationResult("{}", "fake", "fake-evaluator-v1"), null, List.of());
    when(runner.evaluate(any())).thenReturn(leaking);

    assertThat(service().evaluate(attempt)).isEqualTo(EvaluationOutcome.DEFERRED);

    verify(published, never()).publish(any(), any());
    verify(doubts, never()).insert(any());
  }

  @Test
  void whenAnotherConsumerAlreadyPublishedNeitherTheDoubtNorTheEventAreCreated() {
    governedBy(governing(null));
    when(runner.evaluate(any())).thenReturn(doubtful());
    when(published.publish(any(PublishedEvaluation.class), any(EvaluationExplanation.class)))
        .thenReturn(Optional.empty());

    service().evaluate(attempt);

    verify(doubts, never()).insert(any());
    verify(events, never()).enqueueForCourse(any(), anyString(), eq("SCORE_UNDER_REVIEW"), any(), any());
  }
}
