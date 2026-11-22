package ar.edu.utn.frc.tup.piv.llm.application.service.team;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.CertifiedDeployments;
import ar.edu.utn.frc.tup.piv.llm.application.EvaluationProfile;
import ar.edu.utn.frc.tup.piv.llm.application.service.EffectiveRubricResolver.EffectiveDimension;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluationMetrics;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService.ProfileSettings;
import ar.edu.utn.frc.tup.piv.llm.application.service.ModelInvocationService.Prompts;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelNotAssignedException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.baseguide.BaseGuideContext;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.ArbiterRule;
import ar.edu.utn.frc.tup.piv.llm.domain.scoring.StagedScoringRule;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** Con una calibración que certificó al equipo, A, B y el árbitro responden con SUS despliegues certificados (nunca
 * con la asignación vigente de la función) y un miembro certificado que no responde deja la nota en duda. */
class EvaluationTeamRunnerCertifiedTest {
  private static final Duration TIMEOUT = Duration.ofSeconds(30);
  private static final UUID DEPLOYMENT_A = UUID.randomUUID();
  private static final UUID DEPLOYMENT_B = UUID.randomUUID();
  private static final UUID DEPLOYMENT_ARBITER = UUID.randomUUID();
  private static final CertifiedDeployments TEAM = new CertifiedDeployments(DEPLOYMENT_A, DEPLOYMENT_B, DEPLOYMENT_ARBITER);
  private static final List<EffectiveDimension> DIMENSIONS = List.of(
      new EffectiveDimension("clarity", "Claridad", "Explica con claridad", null, new BigDecimal("60"),
          EffectiveDimension.Origin.INSTITUTIONAL),
      new EffectiveDimension("autonomy", "Autonomía", "Trabaja solo", null, new BigDecimal("40"),
          EffectiveDimension.Origin.INSTITUTIONAL));
  private static final List<ArbiterRule> RULES = List.of(
      new ArbiterRule("rubric:clarity", "clarity", "Gana quien cita lo que el alumno explicó"));
  private static final String CHOOSES_B = "{\"schemaVersion\":\"arbiter-1.0\",\"decisions\":["
      + "{\"dimension\":\"clarity\",\"decision\":\"CHOSEN\",\"side\":\"B\",\"rule\":\"rubric:clarity\","
      + "\"reason\":\"motivo de prueba\"}]}";

  private final ModelInvocationService models = mock(ModelInvocationService.class);
  private final EvaluationMetrics metrics = mock(EvaluationMetrics.class);
  private final EvaluationTeamRunner runner = new EvaluationTeamRunner(models, metrics);
  private final List<UUID> deploymentsOfA = new CopyOnWriteArrayList<>();

  private static EvaluationProfile staged() {
    return new EvaluationProfile("none", 4096, TIMEOUT, true, 100L, StagedScoringRule.defaults());
  }

  private static EvaluationTeamRunner.Request request(CertifiedDeployments certified) {
    return new EvaluationTeamRunner.Request(EvaluationTeamPrompt.render(DIMENSIONS), "transcripción", 4, staged(),
        RULES, null, BaseGuideContext.NONE, certified);
  }

  private static String level(int score) {
    return score >= 80 ? "high" : score >= 60 ? "medium" : "low";
  }

  private static String reply(int clarity, int autonomy) {
    return "{\"schemaVersion\":\"team-1.0\",\"dimensions\":[" + dimension("clarity", clarity) + ","
        + dimension("autonomy", autonomy) + "]}";
  }

  private static String dimension(String key, int score) {
    return "{\"unitId\":\"" + key + "\",\"level\":\"" + level(score) + "\",\"score\":" + score
        + ",\"citation\":{\"turn\":1,\"text\":\"el alumno dijo " + key + score + "\"}}";
  }

  private static ModelInvocationResult result(String text) {
    return new ModelInvocationResult(text, "openai-compatible", "certificado");
  }

  private void aAnswers(String text) {
    when(models.invokeWithSettings(eq(ModelFunction.EVALUATOR), any(Prompts.class), any(ProfileSettings.class),
        any(Duration.class), anyList())).thenAnswer(call -> {
          deploymentsOfA.add(((ProfileSettings) call.getArgument(2)).deploymentId());
          return result(text);
        });
  }

  private void member(ModelFunction function, String text) {
    when(models.invokeWithSettings(eq(function), any(Prompts.class), any(ProfileSettings.class),
        any(Duration.class), anyList())).thenReturn(result(text));
  }

  private void memberFails(ModelFunction function, RuntimeException failure) {
    when(models.invokeWithSettings(eq(function), any(Prompts.class), any(ProfileSettings.class),
        any(Duration.class), anyList())).thenThrow(failure);
  }

  private UUID deploymentOf(ModelFunction function) {
    var settings = ArgumentCaptor.forClass(ProfileSettings.class);
    verify(models, org.mockito.Mockito.atLeastOnce()).invokeWithSettings(eq(function), any(Prompts.class),
        settings.capture(), any(Duration.class), anyList());
    assertThat(settings.getAllValues()).extracting(ProfileSettings::deploymentId).containsOnly(
        settings.getAllValues().get(0).deploymentId());
    return settings.getValue().deploymentId();
  }

  @Test
  void aBAndTheArbiterAnswerWithTheirCertifiedDeploymentsEveryone() {
    aAnswers(reply(70, 90));
    member(ModelFunction.EVALUATOR_B, reply(85, 90));
    member(ModelFunction.EVALUATOR_ARBITER, CHOOSES_B);

    TeamResult result = runner.evaluate(request(TEAM));

    assertThat(deploymentsOfA).isNotEmpty().containsOnly(DEPLOYMENT_A);
    assertThat(deploymentOf(ModelFunction.EVALUATOR_B)).isEqualTo(DEPLOYMENT_B);
    assertThat(deploymentOf(ModelFunction.EVALUATOR_ARBITER)).isEqualTo(DEPLOYMENT_ARBITER);
    assertThat(result.doubtful()).isFalse();
    assertThat(result.published()).containsEntry("clarity", 85);
  }

  @Test
  void withoutACertifiedTeamEveryoneKeepsTheAssignedDeploymentOfItsFunction() {
    aAnswers(reply(70, 90));
    when(models.invokeWithSettings(eq(ModelFunction.EVALUATOR_B), any(Prompts.class), any(InferenceSettings.class),
        any(Duration.class), anyList())).thenReturn(result(reply(70, 90)));

    runner.evaluate(request(CertifiedDeployments.NONE));

    assertThat(deploymentsOfA).isNotEmpty().containsOnlyNulls();
    verify(models, never()).invokeWithSettings(eq(ModelFunction.EVALUATOR_B), any(Prompts.class),
        any(ProfileSettings.class), any(Duration.class), anyList());
  }

  @Test
  void aCertifiedBThatIsNoLongerAssignedIsRetriedAndLeavesTheNoteInDoubtNeverTheNoteOfAAlone() {
    aAnswers(reply(70, 90));
    memberFails(ModelFunction.EVALUATOR_B, new ModelNotAssignedException("La función evaluator_b no tiene modelo asignado"));

    TeamResult result = runner.evaluate(request(TEAM));

    verify(models, times(2)).invokeWithSettings(eq(ModelFunction.EVALUATOR_B), any(Prompts.class),
        any(ProfileSettings.class), any(Duration.class), anyList());
    assertThat(result.doubtful()).isTrue();
    assertThat(result.doubt().dimensions()).containsExactly("clarity", "autonomy");
    assertThat(result.doubt().team().dimensions().get("clarity").arbiter().reason())
        .isEqualTo(TeamAssembly.B_UNAVAILABLE);
    assertThat(result.degraded()).containsExactly("EVALUATOR_B:ModelNotAssignedException");
  }

  @Test
  void aCertifiedBWhoseDeploymentIsGoneLeavesTheNoteInDoubtAfterOneRetry() {
    aAnswers(reply(70, 90));
    memberFails(ModelFunction.EVALUATOR_B, new ModelUnavailableException("El despliegue certificado no está disponible"));

    TeamResult result = runner.evaluate(request(TEAM));

    verify(models, times(2)).invokeWithSettings(eq(ModelFunction.EVALUATOR_B), any(Prompts.class),
        any(ProfileSettings.class), any(Duration.class), anyList());
    assertThat(result.doubtful()).isTrue();
  }

  @Test
  void aCertifiedArbiterThatIsNoLongerAssignedIsRetriedAndTheDisagreementStaysInDoubt() {
    aAnswers(reply(70, 90));
    member(ModelFunction.EVALUATOR_B, reply(85, 90));
    memberFails(ModelFunction.EVALUATOR_ARBITER,
        new ModelNotAssignedException("La función evaluator_arbiter no tiene modelo asignado"));

    TeamResult result = runner.evaluate(request(TEAM));

    verify(models, times(2)).invokeWithSettings(eq(ModelFunction.EVALUATOR_ARBITER), any(Prompts.class),
        any(ProfileSettings.class), any(Duration.class), anyList());
    assertThat(result.doubtful()).isTrue();
    assertThat(result.doubt().dimensions()).contains("clarity");
    assertThat(result.degraded()).containsExactly("EVALUATOR_ARBITER:ModelNotAssignedException");
  }

  @Test
  void aCertifiedAThatIsUnavailableDefersTheEvaluationInsteadOfFallingToAnotherModel() {
    memberFails(ModelFunction.EVALUATOR, new ModelUnavailableException("El despliegue certificado no está disponible"));
    member(ModelFunction.EVALUATOR_B, reply(70, 90));

    assertThatThrownBy(() -> runner.evaluate(request(TEAM)))
        .isInstanceOf(TeamEvaluationException.class)
        .hasMessageContaining("certificado")
        .extracting(failure -> ((TeamEvaluationException) failure).kind())
        .isEqualTo(TeamEvaluationException.Kind.UNAVAILABLE);
  }

  @Test
  void aCalibrationThatCertifiedOnlyAIsNotATeamSoAMissingBStillMeansNoTeam() {
    assertThat(new CertifiedDeployments(DEPLOYMENT_A, null, null).teamCertified()).isFalse();
    assertThat(new CertifiedDeployments(DEPLOYMENT_A, DEPLOYMENT_B, null).teamCertified()).isFalse();
    assertThat(TEAM.teamCertified()).isTrue();
    assertThat(CertifiedDeployments.NONE.teamCertified()).isFalse();
  }
}
