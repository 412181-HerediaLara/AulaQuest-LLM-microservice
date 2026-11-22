package ar.edu.utn.frc.tup.piv.llm.application;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.CalibrationInferencePolicy.TeamMember;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationModelCapabilities;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationRepetitionProperties;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.CalibrationTimingProperties;
import ar.edu.utn.frc.tup.piv.llm.application.parameter.StagedScoringProperties;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings;
import org.junit.jupiter.api.Test;

/** Lo certificado es lo aplicado: A, B y el árbitro se llaman al corregir un intento con los mismos
 * settings (temperatura, semilla, {@code topP}, JSON estructurado, tope y razonamiento) con que la
 * calibración los certificó. */
class TeamCallSettingsConsistencyTest {
  private static final EvaluationTeamSettings TEAM =
      new EvaluationTeamSettings("gpt-6-luna", "medium", 6000, "qwen3.8-flash", "none", 1500);
  private static final long SEED = 41L;

  private static CalibrationModelCapabilities everything() {
    return new CalibrationModelCapabilities(new CalibrationModelCapabilities.Inference(true, true, true, false),
        new CalibrationModelCapabilities.Features(false, false, true, false));
  }

  private static CalibrationInferencePolicy calibration() {
    var policy = new CalibrationInferencePolicy(new CalibrationRepetitionProperties(5, 20, 5, 8192, 1, "none"),
        new CalibrationTimingProperties(90_000, 1_200_000L), new StagedScoringProperties(2, 5, 10, 20));
    policy.setTeamSettings(TEAM);
    return policy;
  }

  // Lo que la calibración manda, sin la versión de política (es solo una marca del registro).
  private static InferenceSettings withoutPolicy(InferenceSettings settings) {
    return new InferenceSettings("-", settings.temperature(), settings.topP(), settings.topK(), settings.seed(),
        settings.structuredJson(), settings.maxOutputTokens(), settings.reasoningEffort());
  }

  @Test
  void bAndTheArbiterGetInEvaluationWhatTheCalibrationCertified() {
    var policy = calibration();
    var profile = policy.resolve(everything(), SEED).profile();

    for (TeamMember member : TeamMember.values()) {
      int call = member == TeamMember.EVALUATOR_B ? 1 : TeamCallSettings.ARBITER_FIRST_CALL;
      var certified = policy.resolveMember(everything(), SEED + call, member).settings();
      var applied = TeamCallSettings.ofMember(profile, TEAM, member, call, "evaluator-profile-v3");

      assertThat(withoutPolicy(applied)).as(member.name()).isEqualTo(withoutPolicy(certified));
    }
  }

  @Test
  void aGetsInEvaluationWhatTheCalibrationCertifiedForItsRepetition() {
    var policy = calibration();
    var certified = policy.resolve(everything(), SEED + 3).settings();
    var applied = TeamCallSettings.ofA(policy.resolve(everything(), SEED).profile(), 3, "evaluator-profile-v3");

    assertThat(withoutPolicy(applied)).isEqualTo(withoutPolicy(certified));
  }

  @Test
  void topPAndStructuredJsonAreTheSameOnBothSides() {
    var certified = calibration().resolve(everything(), SEED).settings();
    var applied = TeamCallSettings.ofA(calibration().resolve(everything(), SEED).profile(), 0, "p");

    assertThat(applied.topP()).isEqualTo(certified.topP()).isEqualTo(TeamCallSettings.TOP_P);
    assertThat(applied.structuredJson()).isEqualTo(certified.structuredJson()).isTrue();
  }

  @Test
  void aProfileWithoutTemperatureZeroSendsNoTemperature() {
    var noTemperature = new CalibrationModelCapabilities(new CalibrationModelCapabilities.Inference(true, false, true, false),
        new CalibrationModelCapabilities.Features(false, false, true, false));
    var policy = calibration();
    var profile = policy.resolve(noTemperature, SEED).profile();
    var certified = policy.resolveMember(noTemperature, SEED, TeamMember.ARBITER).settings();

    var applied = TeamCallSettings.ofMember(profile, TEAM, TeamMember.ARBITER, 0, "p");

    assertThat(applied.temperature()).isNull();
    assertThat(certified.temperature()).isNull();
  }

  @Test
  void withoutTeamSettingsTheMembersCarryTheProfileCapAndReasoning() {
    var profile = calibration().resolve(everything(), SEED).profile();

    var settings = TeamCallSettings.ofMember(profile, null, TeamMember.EVALUATOR_B, 0, "p");

    assertThat(settings.maxOutputTokens()).isEqualTo(profile.maxOutputTokens());
    assertThat(settings.reasoningEffort()).isEqualTo(profile.reasoningEffort());
  }
}
