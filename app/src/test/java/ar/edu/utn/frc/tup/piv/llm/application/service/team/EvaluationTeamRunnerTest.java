package ar.edu.utn.frc.tup.piv.llm.application.service.team;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.atMost;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.EvaluationProfile;
import ar.edu.utn.frc.tup.piv.llm.application.EvaluationTeamSettings;
import ar.edu.utn.frc.tup.piv.llm.application.service.EffectiveRubricResolver.EffectiveDimension;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationMetrics;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService.Prompts;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.FunctionModelNotAssignedException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.EvaluationDoubt;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.ArbiterRule;
import ar.edu.utn.frc.tup.piv.llm.domain.scoring.StagedScoringRule;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.IntFunction;
import org.junit.jupiter.api.Test;

/** El equipo: A escalonado con el perfil, B en paralelo, el árbitro donde difieren de nivel. */
class EvaluationTeamRunnerTest {
  private static final Duration TIMEOUT = Duration.ofSeconds(30);

  private final ModelInvocationService models = mock(ModelInvocationService.class);
  private final EvaluationMetrics metrics = mock(EvaluationMetrics.class);
  private final EvaluationTeamRunner runner = new EvaluationTeamRunner(models, metrics);
  private final List<InferenceSettings> settingsSeen = new CopyOnWriteArrayList<>();
  private final List<InferenceSettings> settingsOfB = new CopyOnWriteArrayList<>();
  private final List<InferenceSettings> settingsOfArbiter = new CopyOnWriteArrayList<>();

  private static final List<EffectiveDimension> DIMENSIONS = List.of(
      new EffectiveDimension("clarity", "Claridad", "Explica con claridad", null, new BigDecimal("60"),
          EffectiveDimension.Origin.INSTITUTIONAL),
      new EffectiveDimension("autonomy", "Autonomía", "Trabaja solo", null, new BigDecimal("40"),
          EffectiveDimension.Origin.INSTITUTIONAL));

  private static final List<ArbiterRule> RULES = List.of(
      new ArbiterRule("rubric:clarity", "clarity", "Gana quien cita lo que el alumno explicó"));

  private static EvaluationProfile staged() {
    return new EvaluationProfile("none", 4096, TIMEOUT, true, 100L, StagedScoringRule.defaults());
  }

  private EvaluationTeamRunner.Request request(EvaluationProfile profile, List<ArbiterRule> rules) {
    return new EvaluationTeamRunner.Request(EvaluationTeamPrompt.render(DIMENSIONS), "transcripción", 4, profile, rules);
  }

  private static String level(int score) {
    return score >= 80 ? "high" : score >= 60 ? "medium" : "low";
  }

  private static String reply(int clarity, int autonomy) {
    return "{\"schemaVersion\":\"team-1.0\",\"dimensions\":["
        + dimension("clarity", clarity) + "," + dimension("autonomy", autonomy) + "]}";
  }

  private static String dimension(String key, int score) {
    return "{\"unitId\":\"" + key + "\",\"level\":\"" + level(score) + "\",\"score\":" + score
        + ",\"citation\":{\"turn\":1,\"text\":\"el alumno dijo " + key + score + "\"}}";
  }

  private static ModelInvocationResult result(String text) {
    return new ModelInvocationResult(text, "fake", "fake-model");
  }

  /** A responde según la semilla de la llamada: base 100 más su número. */
  private void aAnswers(IntFunction<String> bySeedNumber) {
    when(models.invokeWithSettings(eq(ModelFunction.EVALUATOR), any(Prompts.class), any(ModelInvocationService.ProfileSettings.class),
        any(Duration.class), anyList())).thenAnswer(invocation -> {
          InferenceSettings settings = ((ModelInvocationService.ProfileSettings) invocation.getArgument(2)).certified();
          settingsSeen.add(settings);
          return result(bySeedNumber.apply((int) (settings.seed() - 100L)));
        });
  }

  private void bAnswers(String text) {
    when(models.invokeWithSettings(eq(ModelFunction.EVALUATOR_B), any(Prompts.class), any(InferenceSettings.class),
        any(Duration.class), anyList())).thenAnswer(call -> {
          settingsOfB.add(call.getArgument(2));
          return result(text);
        });
  }

  private void arbiterAnswers(String text) {
    when(models.invokeWithSettings(eq(ModelFunction.EVALUATOR_ARBITER), any(Prompts.class),
        any(InferenceSettings.class), any(Duration.class), anyList())).thenAnswer(call -> {
          settingsOfArbiter.add(call.getArgument(2));
          return result(text);
        });
  }

  private void bFails(RuntimeException failure) {
    when(models.invokeWithSettings(eq(ModelFunction.EVALUATOR_B), any(Prompts.class), any(InferenceSettings.class),
        any(Duration.class), anyList())).thenThrow(failure);
  }

  private void arbiterFails(RuntimeException failure) {
    when(models.invokeWithSettings(eq(ModelFunction.EVALUATOR_ARBITER), any(Prompts.class),
        any(InferenceSettings.class), any(Duration.class), anyList())).thenThrow(failure);
  }

  private void verifyB(int calls) {
    verify(models, times(calls)).invokeWithSettings(eq(ModelFunction.EVALUATOR_B), any(Prompts.class),
        any(InferenceSettings.class), any(Duration.class), anyList());
  }

  private void verifyArbiter(int calls) {
    verify(models, times(calls)).invokeWithSettings(eq(ModelFunction.EVALUATOR_ARBITER), any(Prompts.class),
        any(InferenceSettings.class), any(Duration.class), anyList());
  }

  @Test
  void twoCallsThatAgreeAndABThatAgreeOnLevelsPublishAsMedianWithoutTheArbiter() {
    aAnswers(number -> reply(90, 70));
    bAnswers(reply(85, 72));

    TeamResult result = runner.evaluate(request(staged(), RULES));

    assertThat(result.doubtful()).isFalse();
    assertThat(result.published()).containsEntry("clarity", 90).containsEntry("autonomy", 70);
    assertThat(result.overall()).isEqualTo(82);
    assertThat(result.degraded()).isEmpty();
    assertThat(result.explanation().confidence()).isEqualByComparingTo("1.00");
    assertThat(result.explanation().justifications().get("clarity")).startsWith("Turno 1: «el alumno dijo clarity90");
    verify(models, times(2)).invokeWithSettings(eq(ModelFunction.EVALUATOR), any(Prompts.class),
        any(ModelInvocationService.ProfileSettings.class), any(Duration.class), anyList());
    verifyB(1);
    verifyArbiter(0);
  }

  @Test
  void aCarriesTheDefaultProfileSettingsMarkedWithTheirOwnPolicyForAModelThatIsNotTheCertifiedOne() {
    var seen = new CopyOnWriteArrayList<ModelInvocationService.ProfileSettings>();
    when(models.invokeWithSettings(eq(ModelFunction.EVALUATOR), any(Prompts.class),
        any(ModelInvocationService.ProfileSettings.class), any(Duration.class), anyList())).thenAnswer(call -> {
          seen.add(call.getArgument(2));
          return result(reply(90, 70));
        });
    bAnswers(reply(90, 70));
    var fallback = new EvaluationProfile("low", 2048, TIMEOUT, false, 7L, StagedScoringRule.defaults());
    var withDefault = new EvaluationTeamRunner.Request(EvaluationTeamPrompt.render(DIMENSIONS), "transcripción", 4,
        staged(), RULES, fallback);

    runner.evaluate(withDefault);

    assertThat(seen).isNotEmpty().allSatisfy(profile -> {
      assertThat(profile.certified().policyVersion()).isEqualTo("evaluator-profile-" + EvaluationProfile.VERSION);
      assertThat(profile.certified().maxOutputTokens()).isEqualTo(4096);
      assertThat(profile.defaults().policyVersion()).isEqualTo("evaluator-default-" + EvaluationProfile.VERSION);
      assertThat(profile.defaults().maxOutputTokens()).isEqualTo(2048);
      assertThat(profile.defaults().reasoningEffort()).isEqualTo("low");
    });
  }

  @Test
  void theCallsOfAUseTheProfileSettingsWithOneSeedPerCall() {
    aAnswers(number -> reply(90, 70));
    bAnswers(reply(90, 70));

    runner.evaluate(request(staged(), RULES));

    assertThat(settingsSeen).extracting(InferenceSettings::seed).containsExactlyInAnyOrder(100L, 101L);
    assertThat(settingsSeen).allSatisfy(settings -> {
      assertThat(settings.temperature()).isEqualTo(0d);
      assertThat(settings.reasoningEffort()).isEqualTo("none");
      assertThat(settings.maxOutputTokens()).isEqualTo(4096);
      assertThat(settings.structuredJson()).isTrue();
    });
  }

  @Test
  void callsThatDoNotAgreeEscalateToFiveAndTheMedianIsPublished() {
    // Las dos primeras difieren 12 en las dos dimensiones (final a más de 10): escala; con cinco la
    // dispersión queda en 12, bajo el umbral de duda de 15.
    int[] clarity = {70, 82, 76, 78, 80};
    aAnswers(number -> reply(clarity[number], clarity[number]));
    bAnswers(reply(78, 78));

    TeamResult result = runner.evaluate(request(staged(), RULES));

    assertThat(result.doubtful()).isFalse();
    assertThat(result.published()).containsEntry("clarity", 78).containsEntry("autonomy", 78);
    verify(models, times(5)).invokeWithSettings(eq(ModelFunction.EVALUATOR), any(Prompts.class),
        any(ModelInvocationService.ProfileSettings.class), any(Duration.class), anyList());
  }

  @Test
  void anUnstableAIsDoubtfulAndKeepsEveryRepetitionAndTheTeamEvidence() {
    int[] clarity = {50, 80, 55, 52, 79};
    aAnswers(number -> reply(clarity[number], 70));
    bAnswers(reply(80, 70));

    TeamResult result = runner.evaluate(request(staged(), RULES));

    assertThat(result.doubtful()).isTrue();
    assertThat(result.doubt().repetitions()).hasSize(5);
    assertThat(result.doubt().dimensions()).containsExactly("clarity");
    var clarityEvidence = result.doubt().team().dimensions().get("clarity");
    assertThat(clarityEvidence.a().quote()).startsWith("el alumno dijo clarity");
    assertThat(clarityEvidence.b().level()).isEqualTo("high");
    assertThat(clarityEvidence.arbiter()).isNull();
    // La nota que se guarda es la mediana de A.
    assertThat(result.published()).containsEntry("clarity", 55).containsEntry("autonomy", 70);
    verifyArbiter(0);
  }

  @Test
  void theArbiterIsAskedWithTheSameContextAndConversationAsAAndBPlusBothVerdicts() {
    var captured = new CopyOnWriteArrayList<Prompts>();
    var seenByA = new CopyOnWriteArrayList<Prompts>();
    when(models.invokeWithSettings(eq(ModelFunction.EVALUATOR), any(Prompts.class),
        any(ModelInvocationService.ProfileSettings.class), any(Duration.class), anyList())).thenAnswer(call -> {
          seenByA.add(call.getArgument(1));
          return result(reply(70, 90));
        });
    bAnswers(reply(85, 90));
    when(models.invokeWithSettings(eq(ModelFunction.EVALUATOR_ARBITER), any(Prompts.class),
        any(InferenceSettings.class), any(Duration.class), anyList())).thenAnswer(call -> {
          captured.add(call.getArgument(1));
          return result("{\"schemaVersion\":\"arbiter-1.0\",\"decisions\":["
              + "{\"dimension\":\"clarity\",\"decision\":\"CHOSEN\",\"side\":\"B\",\"rule\":\"rubric:clarity\","
              + "\"reason\":\"motivo de prueba\"}]}");
        });
    var request = request(staged(), RULES);

    runner.evaluate(request);

    assertThat(captured).hasSize(1);
    Prompts arbiter = captured.get(0);
    // El contexto base es el de A y B, pieza por pieza: la rúbrica con sus criterios y el formato propio del árbitro.
    assertThat(seenByA).isNotEmpty().allSatisfy(prompts -> assertThat(prompts.system())
        .contains(request.rubric().baseContext()));
    assertThat(arbiter.system()).contains(request.rubric().baseContext())
        .contains("- clarity (peso 60): Explica con claridad").contains("arbiter-1.0");
    assertThat(arbiter.user()).startsWith(request.userPrompt()).contains("DIMENSIONES EN DESACUERDO")
        .contains("el alumno dijo clarity70").contains("el alumno dijo clarity85")
        .contains("[rubric:clarity] Gana quien cita lo que el alumno explicó");
  }

  @Test
  void aDisagreementOfLevelResolvedByTheArbiterPublishesTheChosenSide() {
    aAnswers(number -> reply(70, 90));
    bAnswers(reply(85, 90));
    arbiterAnswers("{\"schemaVersion\":\"arbiter-1.0\",\"decisions\":["
        + "{\"dimension\":\"clarity\",\"decision\":\"CHOSEN\",\"side\":\"B\",\"rule\":\"rubric:clarity\",\"reason\":\"motivo de prueba\"}]}");

    TeamResult result = runner.evaluate(request(staged(), RULES));

    assertThat(result.doubtful()).isFalse();
    assertThat(result.published()).containsEntry("clarity", 85).containsEntry("autonomy", 90);
    // Hay una dimensión tomada de B: la nota final se calcula de las dimensiones publicadas.
    assertThat(result.overall()).isNull();
    assertThat(result.explanation().justifications().get("clarity")).contains("clarity85");
    assertThat(result.explanation().confidence()).isEqualByComparingTo("0.50");
    verifyArbiter(1);
  }

  @Test
  void aDisagreementWhereTheArbiterChoosesAKeepsTheNoteOfA() {
    aAnswers(number -> reply(70, 90));
    bAnswers(reply(85, 90));
    arbiterAnswers("{\"schemaVersion\":\"arbiter-1.0\",\"decisions\":["
        + "{\"dimension\":\"clarity\",\"decision\":\"CHOSEN\",\"side\":\"A\",\"rule\":\"rubric:clarity\",\"reason\":\"motivo de prueba\"}]}");

    TeamResult result = runner.evaluate(request(staged(), RULES));

    assertThat(result.doubtful()).isFalse();
    assertThat(result.published()).containsEntry("clarity", 70);
    assertThat(result.overall()).isNotNull();
  }

  @Test
  void theEvidenceNamesTheChosenSideAsAOrBAndNeverAsChosen() {
    aAnswers(number -> reply(70, 90));
    bAnswers(reply(85, 40));
    arbiterAnswers("{\"schemaVersion\":\"arbiter-1.0\",\"decisions\":["
        + "{\"dimension\":\"clarity\",\"decision\":\"CHOSEN\",\"side\":\"B\",\"rule\":\"rubric:clarity\",\"reason\":\"motivo de prueba\"},"
        + "{\"dimension\":\"autonomy\",\"decision\":\"DOUBT\",\"reason\":\"las dos citas valen\"}]}");

    TeamResult result = runner.evaluate(request(staged(), RULES));

    var team = result.doubt().team().dimensions();
    assertThat(team.get("clarity").arbiter().decision()).isEqualTo("B");
    assertThat(team.get("clarity").arbiter().rule()).isEqualTo("rubric:clarity");
    assertThat(team.get("autonomy").arbiter().decision()).isEqualTo("DOUBT");
  }

  @Test
  void aDisagreementThatTheArbiterDeclaresDoubtIsDoubtfulWithItsEvidence() {
    aAnswers(number -> reply(70, 90));
    bAnswers(reply(85, 90));
    arbiterAnswers("{\"schemaVersion\":\"arbiter-1.0\",\"decisions\":["
        + "{\"dimension\":\"clarity\",\"decision\":\"DOUBT\",\"reason\":\"las dos citas valen\"}]}");

    TeamResult result = runner.evaluate(request(staged(), RULES));

    assertThat(result.doubtful()).isTrue();
    assertThat(result.doubt().dimensions()).containsExactly("clarity");
    assertThat(result.doubt().repetitions()).hasSize(2);
    var arbiter = result.doubt().team().dimensions().get("clarity").arbiter();
    assertThat(arbiter.decision()).isEqualTo("DOUBT");
    assertThat(arbiter.reason()).isEqualTo("las dos citas valen");
    assertThat(result.doubt().team().dimensions().get("autonomy").arbiter()).isNull();
    assertThat(result.published()).containsEntry("clarity", 70);
  }

  @Test
  void aDisagreementWithoutAnyRuleIsDoubtfulAndDoesNotCallTheArbiterModel() {
    aAnswers(number -> reply(70, 90));
    bAnswers(reply(85, 90));

    TeamResult result = runner.evaluate(request(staged(), List.of()));

    assertThat(result.doubtful()).isTrue();
    verifyArbiter(0);
  }

  @Test
  void aBThatIsNotAssignedMeansThereIsNoTeamAndTheNoteComesFromAAlone() {
    aAnswers(number -> reply(70, 90));
    bFails(new FunctionModelNotAssignedException(ModelFunction.EVALUATOR_B));

    TeamResult result = runner.evaluate(request(staged(), RULES));

    assertThat(result.doubtful()).isFalse();
    assertThat(result.published()).containsEntry("clarity", 70).containsEntry("autonomy", 90);
    assertThat(result.degraded()).containsExactly("EVALUATOR_B:FunctionModelNotAssignedException");
    assertThat(result.explanation().confidence()).isEqualByComparingTo("0.50");
    verify(metrics).recordTeamDegraded("evaluator_b_FunctionModelNotAssignedException");
    verifyB(1);
  }

  @Test
  void aBWithoutModelOrTurnedOffMeansNoTeamEvenIfTheGatewayReportsItAsUnavailable() {
    aAnswers(number -> reply(70, 90));
    bFails(new ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelNotAssignedException(
        "La función evaluator_b no tiene modelo asignado"));

    TeamResult result = runner.evaluate(request(staged(), RULES));

    assertThat(result.doubtful()).isFalse();
    assertThat(result.published()).containsEntry("clarity", 70);
    assertThat(result.degraded()).containsExactly("EVALUATOR_B:ModelNotAssignedException");
    verifyB(1);
  }

  @Test
  void anArbiterWithoutModelIsNotRetriedAndTheNoteStaysWithA() {
    aAnswers(number -> reply(70, 90));
    bAnswers(reply(85, 90));
    arbiterFails(new ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelNotAssignedException(
        "La función evaluator_arbiter no tiene modelo asignado"));

    TeamResult result = runner.evaluate(request(staged(), RULES));

    verifyArbiter(1);
    assertThat(result.doubtful()).isFalse();
    assertThat(result.published()).containsEntry("clarity", 70);
    assertThat(result.degraded()).containsExactly("EVALUATOR_ARBITER:ModelNotAssignedException");
  }

  @Test
  void aBThatFailsOnceIsRetriedOnceAndTheEvaluationGoesOnWithTheSecondAnswer() {
    aAnswers(number -> reply(85, 90));
    when(models.invokeWithSettings(eq(ModelFunction.EVALUATOR_B), any(Prompts.class), any(InferenceSettings.class),
        any(Duration.class), anyList()))
        .thenThrow(new ModelTimeoutException("tardó"))
        .thenAnswer(call -> {
          settingsOfB.add(call.getArgument(2));
          return result(reply(85, 90));
        });

    TeamResult result = runner.evaluate(request(staged(), RULES));

    assertThat(result.doubtful()).isFalse();
    assertThat(result.degraded()).isEmpty();
    assertThat(result.published()).containsEntry("clarity", 85);
    verifyB(2);
  }

  @Test
  void aBThatKeepsFailingAfterTheRetryLeavesTheWholeEvaluationInDoubtNeverTheNoteOfAAlone() {
    aAnswers(number -> reply(70, 90));
    bFails(new ModelTimeoutException("tardó"));

    TeamResult result = runner.evaluate(request(staged(), RULES));

    verifyB(2);
    assertThat(result.doubtful()).isTrue();
    assertThat(result.doubt().dimensions()).containsExactly("clarity", "autonomy");
    assertThat(result.degraded()).containsExactly("EVALUATOR_B:ModelTimeoutException");
    var evidence = result.doubt().team().dimensions().get("clarity");
    assertThat(evidence.b()).isNull();
    assertThat(evidence.arbiter().decision()).isEqualTo("DOUBT");
    assertThat(evidence.arbiter().reason()).isEqualTo(TeamAssembly.B_UNAVAILABLE);
    verifyArbiter(0);
  }

  @Test
  void aBThatRespondsBadlyTwiceAlsoLeavesTheEvaluationInDoubt() {
    aAnswers(number -> reply(70, 90));
    bAnswers("no es json");

    TeamResult result = runner.evaluate(request(staged(), RULES));

    verifyB(2);
    assertThat(result.doubtful()).isTrue();
    assertThat(result.degraded()).hasSize(1).first().asString().startsWith("EVALUATOR_B:");
  }

  @Test
  void anArbiterThatFailsOnceIsRetriedOnceAndItsSecondAnswerDecides() {
    aAnswers(number -> reply(70, 90));
    bAnswers(reply(85, 90));
    when(models.invokeWithSettings(eq(ModelFunction.EVALUATOR_ARBITER), any(Prompts.class),
        any(InferenceSettings.class), any(Duration.class), anyList()))
        .thenThrow(new ModelTimeoutException("tardó"))
        .thenReturn(result("{\"schemaVersion\":\"arbiter-1.0\",\"decisions\":[{\"dimension\":\"clarity\","
            + "\"decision\":\"CHOSEN\",\"side\":\"A\",\"rule\":\"rubric:clarity\",\"reason\":\"motivo de prueba\"}]}"));

    TeamResult result = runner.evaluate(request(staged(), RULES));

    verifyArbiter(2);
    assertThat(result.doubtful()).isFalse();
    assertThat(result.degraded()).isEmpty();
    assertThat(result.published()).containsEntry("clarity", 70);
  }

  @Test
  void anArbiterThatKeepsFailingAfterTheRetryLeavesTheDisagreementInDoubt() {
    aAnswers(number -> reply(70, 90));
    bAnswers(reply(85, 90));
    arbiterFails(new ModelTimeoutException("tardó"));

    TeamResult result = runner.evaluate(request(staged(), RULES));

    verifyArbiter(2);
    assertThat(result.doubtful()).isTrue();
    assertThat(result.doubt().dimensions()).containsExactly("clarity");
    assertThat(result.degraded()).containsExactly("EVALUATOR_ARBITER:ModelTimeoutException");
    assertThat(result.doubt().team().dimensions().get("clarity").arbiter().decision()).isEqualTo("DOUBT");
    assertThat(result.doubt().team().dimensions().get("autonomy").arbiter()).isNull();
  }

  @Test
  void bAndTheArbiterAreCalledWithTheSettingsTheCalibrationCertified() {
    var withTeam = new EvaluationTeamRunner(models, metrics,
        new EvaluationTeamSettings("gpt-6-luna", "medium", 6000, "qwen3.8-flash", "none", 1500));
    aAnswers(number -> reply(70, 90));
    bAnswers(reply(85, 90));
    arbiterAnswers("{\"schemaVersion\":\"arbiter-1.0\",\"decisions\":[{\"dimension\":\"clarity\","
        + "\"decision\":\"DOUBT\",\"reason\":\"las dos citas valen\"}]}");

    withTeam.evaluate(request(staged(), RULES));

    assertThat(settingsOfB).hasSize(1).allSatisfy(settings -> {
      assertThat(settings.temperature()).isEqualTo(0d);
      assertThat(settings.topP()).isEqualTo(1d);
      assertThat(settings.structuredJson()).isTrue();
      assertThat(settings.seed()).isEqualTo(100L);
      assertThat(settings.maxOutputTokens()).isEqualTo(6000);
      assertThat(settings.reasoningEffort()).isEqualTo("medium");
    });
    assertThat(settingsOfArbiter).hasSize(1).allSatisfy(settings -> {
      assertThat(settings.temperature()).isEqualTo(0d);
      assertThat(settings.topP()).isEqualTo(1d);
      assertThat(settings.structuredJson()).isTrue();
      assertThat(settings.seed()).isEqualTo(102L);
      assertThat(settings.maxOutputTokens()).isEqualTo(1500);
      assertThat(settings.reasoningEffort()).isEqualTo("none");
    });
  }

  @Test
  void theLegacyProfileMakesFiveFixedCallsWithTheProviderReasoningAnd4096Tokens() {
    // El perfil legacy parte de la semilla 0; aAnswers resta 100.
    aAnswers(number -> reply(160 + number, 80));
    bAnswers(reply(62, 80));

    TeamResult result = runner.evaluate(request(EvaluationProfile.legacy(TIMEOUT), RULES));

    verify(models, times(5)).invokeWithSettings(eq(ModelFunction.EVALUATOR), any(Prompts.class),
        any(ModelInvocationService.ProfileSettings.class), any(Duration.class), anyList());
    assertThat(settingsSeen).allSatisfy(settings -> {
      assertThat(settings.reasoningEffort()).isNull();
      assertThat(settings.maxOutputTokens()).isEqualTo(4096);
    });
    // Mediana de 60..64.
    assertThat(result.published()).containsEntry("clarity", 62);
  }

  @Test
  void aSingleValidCallOfAUnderTheFixedRuleWithBDownIsDeferredInsteadOfAnInvalidDoubt() {
    // El perfil legacy parte de la semilla 0 (número -100): solo la primera llamada sirve.
    aAnswers(number -> number == -100 ? reply(70, 90) : "no es json");
    bFails(new ModelTimeoutException("tardó"));

    assertThatThrownBy(() -> runner.evaluate(request(EvaluationProfile.legacy(TIMEOUT), RULES)))
        .isInstanceOfSatisfying(TeamEvaluationException.class, failure -> {
          assertThat(failure.kind()).isEqualTo(TeamEvaluationException.Kind.UNAVAILABLE);
          assertThat(failure).hasMessage(TeamAssembly.SINGLE_READING);
        });
    verifyB(2);
  }

  @Test
  void twoValidCallsOfAUnderTheFixedRuleWithBDownStillLeaveARecordableDoubt() {
    aAnswers(number -> number <= -99 ? reply(70, 90) : "no es json");
    bFails(new ModelTimeoutException("tardó"));

    TeamResult result = runner.evaluate(request(EvaluationProfile.legacy(TIMEOUT), RULES));

    assertThat(result.doubtful()).isTrue();
    assertThat(result.doubt().repetitions()).hasSize(EvaluationDoubt.MIN_REPETITIONS);
    assertThat(new EvaluationDoubt.Evidence(result.doubt().repetitions().stream()
        .map(r -> new EvaluationDoubt.Repetition(r.finalScore(), r.dimensions())).toList(),
        result.doubt().dimensions(), result.doubt().team()).repetitions()).hasSize(2);
  }

  @Test
  void whenEveryCallOfAIsInvalidTheEvaluationIsDeferredAsAnInvalidResponse() {
    aAnswers(number -> "no es json");
    bAnswers(reply(70, 90));

    assertThatThrownBy(() -> runner.evaluate(request(staged(), RULES)))
        .isInstanceOfSatisfying(TeamEvaluationException.class,
            failure -> assertThat(failure.kind()).isEqualTo(TeamEvaluationException.Kind.INVALID_RESPONSE));
    // Una respuesta inválida se reemplaza con otra llamada, hasta el tope.
    verify(models, times(5)).invokeWithSettings(eq(ModelFunction.EVALUATOR), any(Prompts.class),
        any(ModelInvocationService.ProfileSettings.class), any(Duration.class), anyList());
  }

  @Test
  void whenTheModelOfAIsDownTheFirstBatchCutsAndTheEvaluationIsDeferredAsUnavailable() {
    when(models.invokeWithSettings(eq(ModelFunction.EVALUATOR), any(Prompts.class), any(ModelInvocationService.ProfileSettings.class),
        any(Duration.class), anyList())).thenThrow(new ModelUnavailableException("sin modelo"));
    bAnswers(reply(70, 90));

    assertThatThrownBy(() -> runner.evaluate(request(staged(), RULES)))
        .isInstanceOfSatisfying(TeamEvaluationException.class,
            failure -> assertThat(failure.kind()).isEqualTo(TeamEvaluationException.Kind.UNAVAILABLE));
    // La primera tanda lanza 2 llamadas en paralelo y la falla fatal cancela la
    // otra: según cómo se agenden los hilos, esa llega o no al modelo. Lo que
    // no puede pasar es una segunda tanda (la regla permite hasta 5).
    verify(models, atLeast(1)).invokeWithSettings(eq(ModelFunction.EVALUATOR), any(Prompts.class),
        any(ModelInvocationService.ProfileSettings.class), any(Duration.class), anyList());
    verify(models, atMost(StagedScoringRule.DEFAULT_INITIAL_CALLS)).invokeWithSettings(eq(ModelFunction.EVALUATOR),
        any(Prompts.class), any(ModelInvocationService.ProfileSettings.class), any(Duration.class), anyList());
  }

  @Test
  void aTimeoutOfOneCallIsReplacedWithAnotherCall() {
    var calls = new java.util.concurrent.atomic.AtomicInteger();
    when(models.invokeWithSettings(eq(ModelFunction.EVALUATOR), any(Prompts.class), any(ModelInvocationService.ProfileSettings.class),
        any(Duration.class), anyList())).thenAnswer(invocation -> {
          if (calls.getAndIncrement() == 0) {
            throw new ModelTimeoutException("tardó");
          }
          return result(reply(70, 90));
        });
    bAnswers(reply(70, 90));

    TeamResult result = runner.evaluate(request(staged(), RULES));

    assertThat(result.published()).containsEntry("clarity", 70);
    assertThat(calls.get()).isEqualTo(3);
  }
}
