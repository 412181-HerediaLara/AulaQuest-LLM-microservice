package ar.edu.utn.frc.tup.piv.llm.application;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.CalibrationInferencePolicy.TeamMember;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationModelCapabilities;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationRepetitionProperties;
import org.junit.jupiter.api.Test;

/** Lo que se certifica es lo que se aplica: B y el árbitro se llaman en la calibración con el mismo
 * razonamiento y el mismo tope que en la evaluación de intentos, ambos de {@code llm.evaluation-team.*}. */
class CalibrationTeamMemberSettingsConsistencyTest {
  private static final EvaluationTeamSettings TEAM =
      new EvaluationTeamSettings("gpt-6-luna", "medium", 6000, "qwen3.8-flash", "none", 1500);

  private static CalibrationModelCapabilities capabilities() {
    return new CalibrationModelCapabilities(new CalibrationModelCapabilities.Inference(true, true, true, true),
        new CalibrationModelCapabilities.Features(true, true, true, true));
  }

  @Test
  void bAndTheArbiterUseTheTeamSettingsNotTheProfileOnes() {
    var policy = new CalibrationInferencePolicy(new CalibrationRepetitionProperties(5));
    policy.setTeamSettings(TEAM);

    var b = policy.resolveMember(capabilities(), 3L, TeamMember.EVALUATOR_B).settings();
    var arbiter = policy.resolveMember(capabilities(), 3L, TeamMember.ARBITER).settings();

    assertThat(b.reasoningEffort()).isEqualTo(TEAM.evaluatorBReasoningEffort());
    assertThat(b.maxOutputTokens()).isEqualTo(TEAM.evaluatorBMaxOutputTokens());
    assertThat(arbiter.reasoningEffort()).isEqualTo(TEAM.arbiterReasoningEffort());
    assertThat(arbiter.maxOutputTokens()).isEqualTo(TEAM.arbiterMaxOutputTokens());
  }

  @Test
  void aProfileValueDoesNotLeakIntoTheMembers() {
    var policy = new CalibrationInferencePolicy(new CalibrationRepetitionProperties(5));
    policy.setTeamSettings(TEAM);

    var profile = policy.resolve(capabilities(), 3L).settings();
    var b = policy.resolveMember(capabilities(), 3L, TeamMember.EVALUATOR_B).settings();

    assertThat(b.maxOutputTokens()).isNotEqualTo(profile.maxOutputTokens());
    assertThat(b.seed()).isEqualTo(profile.seed());
    assertThat(b.temperature()).isEqualTo(profile.temperature());
  }

  @Test
  void withoutTeamSettingsTheMembersKeepTheProfileSettings() {
    var policy = new CalibrationInferencePolicy(new CalibrationRepetitionProperties(5));

    assertThat(policy.resolveMember(capabilities(), 3L, TeamMember.ARBITER).settings())
        .isEqualTo(policy.resolve(capabilities(), 3L).settings());
  }
}
