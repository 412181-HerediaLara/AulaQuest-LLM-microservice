package ar.edu.utn.frc.tup.piv.llm.application;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.parameter.Par14Thresholds;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationCaseResultPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationRunProgressPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EffectiveRubricConfigurationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.GoldenSetCasesPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationEvaluationRunner;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationWorkflowService;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService.EvaluatorInvocationOptions;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Dimension;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.InvalidModelResponseException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationRun;
import ar.edu.utn.frc.tup.piv.llm.domain.goldenset.GoldenSetCaseDetail;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Los escenarios de `LLM-S03-H01` que hasta esta historia estaban marcados "no demostrable hoy":
 * una calibración corrida de punta a punta termina PASSED o FAILED según PAR-14, y un error de
 * invocación no deja el run colgado en RUNNING.
 */
class CalibrationEvaluationRunnerTest {
  private final ObjectMapper mapper = new ObjectMapper();
  private final ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext scope = new ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext();
  private final Par14Thresholds limits = new Par14Thresholds(null, null, scope);
  private ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext.Binding boundOrganization;
  private final UUID runId = UUID.randomUUID();
  private final UUID rubricVersionId = UUID.randomUUID();
  private final UUID goldenSetVersionId = UUID.randomUUID();

  @BeforeEach
  void publishEffectivePlatformThresholds() throws Exception {
    boundOrganization = scope.bindOrganization(TestOrganization.ID);
    limits.update(TestOrganization.ID, mapper.readTree("{\"average\":5,\"dimension\":10}"), 0L);
  }

  @org.junit.jupiter.api.AfterEach
  void unbindInstitutionalOrganization() {
    boundOrganization.close();
  }

  @Test
  void unavailablePlatformThresholdsFailBeforeEitherKindEvaluatesCases() {
    for (String kind : List.of("STANDARD", "MODULAR_CUSTOM")) {
      var runs = mock(CalibrationRunProgressPort.class);
      var run = mock(CalibrationRun.class);
      when(runs.findById(runId)).thenReturn(Optional.of(run));
      var rubrics = mock(EffectiveRubricConfigurationPort.class);
      when(rubrics.rubricKindOf(any())).thenReturn(kind);
      var results = mock(CalibrationCaseResultPort.class);
      var models = mock(ModelInvocationService.class);
      var workflow = mock(CalibrationWorkflowService.class);
      var runner = new CalibrationEvaluationRunner(
          new CalibrationEvaluationRunner.Repositories(runs, results, rubrics, mock(GoldenSetCasesPort.class)),
          models, workflow, mapper, 8000, new Par14Thresholds());

      runner.run(runId);

      verify(workflow).finish(runId, false);
      verify(models, never()).invokeEvaluator(any(), anyString(), anyString(), any(), any(EvaluatorInvocationOptions.class));
      verify(results, never()).record(any());
    }
  }

  @Test
  void theSpringProxyDoesNotOpenATransactionAroundTheLegacyProviderCall() {
    var caseResults = mock(CalibrationCaseResultPort.class);
    var models = mock(ModelInvocationService.class);
    when(models.invokeEvaluator(eq(ModelFunction.EVALUATOR), anyString(), anyString(), any(),
        any(EvaluatorInvocationOptions.class))).thenAnswer(invocation -> {
          org.assertj.core.api.Assertions.assertThat(
              org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
          org.assertj.core.api.Assertions.assertThat(
              ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope.current().domain())
              .isEqualTo(ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain.PLATFORM);
          return new ModelInvocationResult(structuredScores(71,
              invocation.<EvaluatorInvocationOptions>getArgument(4).expectedProfileHash()), "fake", "fake-evaluator-v1");
        });
    var workflow = mock(CalibrationWorkflowService.class);
    var runner = runnerWith(caseResults, models, workflow, humanScoresAllSeventy());
    var proxy = new org.springframework.aop.framework.ProxyFactory(runner);
    proxy.setProxyTargetClass(true);
    proxy.addAdvice(new org.springframework.transaction.interceptor.TransactionInterceptor(
        new org.springframework.jdbc.datasource.DataSourceTransactionManager(mock(javax.sql.DataSource.class)),
        new org.springframework.transaction.annotation.AnnotationTransactionAttributeSource()));

    ((CalibrationEvaluationRunner) proxy.getProxy()).run(runId);

    verify(workflow).finish(runId, true);
  }

  @Test
  void aRunWhoseModelScoresAreCloseToHumanScoresEndsPassed() {
    var caseResults = mock(CalibrationCaseResultPort.class);
    var models = mock(ModelInvocationService.class);
    when(models.invokeEvaluator(eq(ModelFunction.EVALUATOR), anyString(), anyString(), any(), any(EvaluatorInvocationOptions.class)))
        .thenAnswer(invocation -> new ModelInvocationResult(
            structuredScores(71, invocation.<EvaluatorInvocationOptions>getArgument(4).expectedProfileHash()), "fake", "fake-evaluator-v1"));
    var workflow = mock(CalibrationWorkflowService.class);
    var runner = runnerWith(caseResults, models, workflow, humanScoresAllSeventy());

    runner.run(runId);

    verify(workflow).finish(runId, true);
    verify(caseResults).record(any());
  }

  @Test
  void aStricterPar14MakesTheSameCloseRunFail() throws Exception {
    limits.update(TestOrganization.ID, mapper.readTree("{\"average\":0.5,\"dimension\":0}"), 1);
    var models = mock(ModelInvocationService.class);
    when(models.invokeEvaluator(eq(ModelFunction.EVALUATOR), anyString(), anyString(), any(), any(EvaluatorInvocationOptions.class)))
        .thenAnswer(invocation -> new ModelInvocationResult(
            structuredScores(71, invocation.<EvaluatorInvocationOptions>getArgument(4).expectedProfileHash()), "fake", "fake-evaluator-v1"));
    var workflow = mock(CalibrationWorkflowService.class);

    runnerWith(mock(CalibrationCaseResultPort.class), models, workflow, humanScoresAllSeventy()).run(runId);

    verify(workflow).finish(runId, false);
  }

  @Test
  void aLooserPar14MakesTheSameFarRunPass() throws Exception {
    limits.update(TestOrganization.ID, mapper.readTree("{\"average\":100,\"dimension\":100}"), 1);
    var models = mock(ModelInvocationService.class);
    when(models.invokeEvaluator(eq(ModelFunction.EVALUATOR), anyString(), anyString(), any(), any(EvaluatorInvocationOptions.class)))
        .thenAnswer(invocation -> new ModelInvocationResult(
            structuredScores(10, invocation.<EvaluatorInvocationOptions>getArgument(4).expectedProfileHash()), "fake", "fake-evaluator-v1"));
    var workflow = mock(CalibrationWorkflowService.class);

    runnerWith(mock(CalibrationCaseResultPort.class), models, workflow, humanScoresAllSeventy()).run(runId);

    verify(workflow).finish(runId, true);
  }

  @Test
  void aRunWhoseModelScoresDeviateFarFromHumanScoresEndsFailed() {
    var caseResults = mock(CalibrationCaseResultPort.class);
    var models = mock(ModelInvocationService.class);
    when(models.invokeEvaluator(eq(ModelFunction.EVALUATOR), anyString(), anyString(), any(), any(EvaluatorInvocationOptions.class)))
        .thenAnswer(invocation -> new ModelInvocationResult(
            structuredScores(10, invocation.<EvaluatorInvocationOptions>getArgument(4).expectedProfileHash()), "fake", "fake-evaluator-v1"));
    var workflow = mock(CalibrationWorkflowService.class);
    var runner = runnerWith(caseResults, models, workflow, humanScoresAllSeventy());

    runner.run(runId);

    verify(workflow).finish(runId, false);
  }

  @Test
  void aModelInvocationFailureEndsTheRunFailedInsteadOfHangingInRunning() {
    var caseResults = mock(CalibrationCaseResultPort.class);
    var models = mock(ModelInvocationService.class);
    when(models.invokeEvaluator(eq(ModelFunction.EVALUATOR), anyString(), anyString(), any(), any(EvaluatorInvocationOptions.class)))
        .thenThrow(new InvalidModelResponseException("boom"));
    var workflow = mock(CalibrationWorkflowService.class);
    var runner = runnerWith(caseResults, models, workflow, humanScoresAllSeventy());

    runner.run(runId);

    verify(workflow).finish(runId, false);
    verify(caseResults, never()).record(any());
  }

  @Test
  void rejectsProfileHashMismatchInsteadOfRecordingCalibrationScores() {
    var caseResults = mock(CalibrationCaseResultPort.class);
    var models = mock(ModelInvocationService.class);
    when(models.invokeEvaluator(eq(ModelFunction.EVALUATOR), anyString(), anyString(), any(), any(EvaluatorInvocationOptions.class)))
        .thenAnswer(invocation -> new ModelInvocationResult(
            wrongProfileScores(71, invocation.<EvaluatorInvocationOptions>getArgument(4).expectedProfileHash()), "fake", "fake-evaluator-v1"));
    var workflow = mock(CalibrationWorkflowService.class);
    runnerWith(caseResults, models, workflow, humanScoresAllSeventy()).run(runId);
    verify(workflow).finish(runId, false);
    verify(caseResults, never()).record(any());
  }

  @Test
  void aRunThatDisappearedBeforeEvaluationIsSkippedSilently() {
    var runs = mock(CalibrationRunProgressPort.class);
    when(runs.findById(runId)).thenReturn(Optional.empty());
    var workflow = mock(CalibrationWorkflowService.class);
    var runner =
        new CalibrationEvaluationRunner(
            new CalibrationEvaluationRunner.Repositories(
                runs,
                mock(CalibrationCaseResultPort.class),
                mock(EffectiveRubricConfigurationPort.class),
                mock(GoldenSetCasesPort.class)),
            mock(ModelInvocationService.class),
            workflow,
            mapper,
            1000,
            new Par14Thresholds());

    runner.run(runId);

    verify(workflow, never()).finish(any(), org.mockito.ArgumentMatchers.anyBoolean());
  }

  @org.junit.jupiter.params.ParameterizedTest
  @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
  void preservesProducerScopeAndCourseWhileFillingOnlyAMissingDomain(boolean known) {
    var current = new ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution(
        known ? ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain.EVALUATOR
            : ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain.UNATTRIBUTED,
        UUID.randomUUID(), UUID.randomUUID());
    var models = mock(ModelInvocationService.class);
    when(models.invokeEvaluator(eq(ModelFunction.EVALUATOR), anyString(), anyString(), any(),
        any(EvaluatorInvocationOptions.class))).thenAnswer(invocation -> {
          var active = ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope.current();
          org.assertj.core.api.Assertions.assertThat(active.courseCohortId()).isEqualTo(current.courseCohortId());
          org.assertj.core.api.Assertions.assertThat(active.userId()).isEqualTo(current.userId());
          org.assertj.core.api.Assertions.assertThat(active.domain()).isEqualTo(
              known ? current.domain() : ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain.PLATFORM);
          return new ModelInvocationResult(structuredScores(71,
              invocation.<EvaluatorInvocationOptions>getArgument(4).expectedProfileHash()), "fake", "fake-evaluator-v1");
        });
    var runner = runnerWith(mock(CalibrationCaseResultPort.class), models,
        mock(CalibrationWorkflowService.class), humanScoresAllSeventy());
    ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope.with(current, () -> {
      runner.run(runId);
      org.assertj.core.api.Assertions.assertThat(
          ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope.current()).isEqualTo(current);
      return null;
    });
    verify(models).invokeEvaluator(eq(ModelFunction.EVALUATOR), anyString(), anyString(), any(),
        any(EvaluatorInvocationOptions.class));
  }

  private CalibrationEvaluationRunner runnerWith(
      CalibrationCaseResultPort caseResults,
      ModelInvocationService models,
      CalibrationWorkflowService workflow,
      String humanScoresJson) {
    var runs = mock(CalibrationRunProgressPort.class);
    when(runs.findById(runId))
        .thenReturn(
            Optional.of(
                new CalibrationRun(runId, "RUNNING", 0, rubricVersionId, goldenSetVersionId, UUID.randomUUID(), 0.0, 1, "mock", java.time.Instant.now(), java.time.Instant.now())));

    var rubrics = mock(EffectiveRubricConfigurationPort.class);
    when(rubrics.weightsAndPrompts(rubricVersionId))
        .thenReturn(
            List.of(
                dimension(Dimension.AUTONOMY, 30),
                dimension(Dimension.CLARITY, 25),
                dimension(Dimension.PROGRESSION, 20),
                dimension(Dimension.COMPLIANCE, 15),
                dimension(Dimension.EFFICIENCY, 10)));

    var goldenSets = mock(GoldenSetCasesPort.class);
    try {
      var testCase =
          new GoldenSetCaseDetail(
              UUID.randomUUID(),
              mapper.readTree("[{\"role\":\"alumno\",\"content\":\"hola\"}]"),
              mapper.readTree("{\"desafioId\":\"d1\"}"),
              mapper.readTree(humanScoresJson));
      when(goldenSets.casesOf(goldenSetVersionId)).thenReturn(List.of(testCase));
    } catch (Exception exception) {
      throw new IllegalStateException(exception);
    }

    return new CalibrationEvaluationRunner(
        new CalibrationEvaluationRunner.Repositories(runs, caseResults, rubrics, goldenSets),
        models,
        workflow,
        mapper,
        1000,
        limits);
  }

  private String humanScoresAllSeventy() {
    return "{\"autonomy\":70,\"clarity\":70,\"progression\":70,\"compliance\":70,\"efficiency\":70}";
  }

  private String structuredScores(int value, String hash) {
    return "{\"schemaVersion\":\"1.0\",\"profileHash\":\"" + hash
        + "\",\"scores\":[{\"unitId\":\"autonomy\",\"score\":" + value
        + "},{\"unitId\":\"clarity\",\"score\":" + value
        + "},{\"unitId\":\"progression\",\"score\":" + value
        + "},{\"unitId\":\"compliance\",\"score\":" + value
        + "},{\"unitId\":\"efficiency\",\"score\":" + value + "}]}";
  }

  private String wrongProfileScores(int value, String expectedHash) {
    return structuredScores(value, expectedHash).replaceFirst(expectedHash, "f".repeat(64));
  }

  private String sha256(String value) {
    try {
      return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
          .digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    } catch (java.security.NoSuchAlgorithmException exception) {
      throw new IllegalStateException(exception);
    }
  }

  private RubricDraftService.DimensionInput dimension(Dimension key, int weight) {
    return new RubricDraftService.DimensionInput(
        key,
        key.name(),
        "criterio de " + key,
        new RubricDraftService.Anchors(
            new RubricDraftService.Anchor("bajo", 25, "ejemplo bajo"),
            new RubricDraftService.Anchor("medio", 60, "ejemplo medio"),
            new RubricDraftService.Anchor("alto", 90, "ejemplo alto")),
        BigDecimal.valueOf(weight));
  }
  @Test
  void aModularCustomRubricExecutesWithFreeDimensionKeys() throws Exception {
    var rubrics = mock(EffectiveRubricConfigurationPort.class);
    when(rubrics.rubricKindOf(any())).thenReturn("MODULAR_CUSTOM");
    when(rubrics.effectiveDimensions(rubricVersionId)).thenReturn(List.of(
        new RubricDraftService.DimensionCustomInput(
            "argumentacion", "Argumentación", "Sostiene sus decisiones", null, BigDecimal.valueOf(60)),
        new RubricDraftService.DimensionCustomInput(
            "evidencia", "Evidencia", "Usa evidencia verificable", null, BigDecimal.valueOf(40))));
    var runs = mock(CalibrationRunProgressPort.class);
    when(runs.findById(runId))
        .thenReturn(
            Optional.of(
                new CalibrationRun(runId, "RUNNING", 0, rubricVersionId, goldenSetVersionId, UUID.randomUUID(), 0.0, 1, "mock", java.time.Instant.now(), java.time.Instant.now())));

    var models = mock(ModelInvocationService.class);
    when(models.invokeEvaluator(
        eq(ModelFunction.EVALUATOR), anyString(), anyString(), any(), any(EvaluatorInvocationOptions.class)))
        .thenAnswer(invocation -> new ModelInvocationResult(
            modularScores(invocation.<EvaluatorInvocationOptions>getArgument(4).expectedProfileHash()),
            "fake", "fake-evaluator-v1"));
    var workflow = mock(CalibrationWorkflowService.class);
    var goldenSets = mock(GoldenSetCasesPort.class);
    var testCase = new GoldenSetCaseDetail(
        UUID.randomUUID(), mapper.readTree("[{\"role\":\"alumno\",\"content\":\"hola\"}]"),
        mapper.readTree("{\"desafioId\":\"d1\"}"),
        mapper.readTree("{\"argumentacion\":70,\"evidencia\":70}"));
    when(goldenSets.casesOf(goldenSetVersionId)).thenReturn(List.of(testCase));

    var platformLimits = new Par14Thresholds(null, null, scope);
    platformLimits.update(TestOrganization.ID, mapper.readTree("{\"average\":5,\"dimension\":10}"), 0L);
    var runner = new CalibrationEvaluationRunner(
            new CalibrationEvaluationRunner.Repositories(
                runs,
                mock(CalibrationCaseResultPort.class),
                rubrics,
                goldenSets),
            models,
            workflow,
            mapper,
            1000,
            platformLimits);

    runner.run(runId);

    verify(workflow).finish(runId, true);
    verify(models).invokeEvaluator(
        eq(ModelFunction.EVALUATOR), anyString(), anyString(), any(), any(EvaluatorInvocationOptions.class));
  }

  private String modularScores(String hash) {
    return "{\"schemaVersion\":\"1.0\",\"profileHash\":\"" + hash
        + "\",\"scores\":[{\"unitId\":\"argumentacion\",\"score\":70},"
        + "{\"unitId\":\"evidencia\",\"score\":70}]}";
  }
}
