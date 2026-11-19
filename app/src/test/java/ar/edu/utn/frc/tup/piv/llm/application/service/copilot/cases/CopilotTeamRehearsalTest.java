package ar.edu.utn.frc.tup.piv.llm.application.service.copilot.cases;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.ArbiterReading;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.ArbiterSide;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.EvaluationLevel;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.MemberReading;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.TeamDimensionOutcome;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam.TeamResolution;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.Test;

class CopilotTeamRehearsalTest {
  private static final MemberReading A = new MemberReading(EvaluationLevel.LOW, 40, 0, "a");
  private static final MemberReading B = new MemberReading(EvaluationLevel.HIGH, 80, 0, "b");

  @Test
  void agreementHasNoDifference() {
    var result = CopilotTeamRehearsal.from(List.of(outcome("x", TeamResolution.AGREED, 40, null)),
        new ObjectMapper());
    assertThat(result.scores()).containsEntry("x", 40);
    assertThat(result.detail().path("has_differences").asBoolean()).isFalse();
    assertThat(result.detail().path("dimensions").get(0).path("outcome").asText()).isEqualTo("AGREED");
  }

  @Test
  void arbitrationSelectsSideAndDoubtHasNoFinalScore() {
    var chosen = new ArbiterReading(ArbiterReading.CHOSEN, ArbiterSide.B, "R3", null);
    var doubt = new ArbiterReading(ArbiterReading.DOUBT, null, null, "duda");
    var result = CopilotTeamRehearsal.from(List.of(outcome("x", TeamResolution.ARBITER_B, 80, chosen),
        outcome("y", TeamResolution.DOUBT, null, doubt)), new ObjectMapper());
    assertThat(result.scores()).containsOnlyKeys("x").containsEntry("x", 80);
    assertThat(result.detail().path("has_differences").asBoolean()).isTrue();
    var dimensions = result.detail().path("dimensions");
    assertThat(dimensions.get(0).path("chosen").asText()).isEqualTo("SECONDARY");
    assertThat(dimensions.get(0).path("rule").asText()).isEqualTo("R3");
    assertThat(dimensions.get(1).path("outcome").asText()).isEqualTo("DOUBT");
    assertThat(dimensions.get(1).has("final")).isFalse();
  }

  private static TeamDimensionOutcome outcome(String key, TeamResolution resolution, Integer score,
      ArbiterReading arbiter) {
    return new TeamDimensionOutcome(key, resolution, EvaluationLevel.LOW, score, A, B, arbiter, null);
  }
}
