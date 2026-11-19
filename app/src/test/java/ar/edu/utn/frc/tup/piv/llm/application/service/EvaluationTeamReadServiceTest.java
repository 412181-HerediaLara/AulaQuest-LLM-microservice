package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.AssignmentWarning;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluationTeamReadPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.EvaluationTeamReadPort.Member;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class EvaluationTeamReadServiceTest {
  private final EvaluationTeamReadPort port = mock(EvaluationTeamReadPort.class);
  private final EvaluationTeamReadService service = new EvaluationTeamReadService(port);

  private static Member member(ModelFunction function, String modelId) {
    return new Member(function, UUID.randomUUID(), UUID.randomUUID(), "copilot", "openai-compatible", modelId,
        null, null);
  }

  @Test
  void listsTheFourFunctionsInOrderAndLeavesTheUnassignedOnesEmpty() {
    when(port.read(EvaluationTeamReadService.TEAM)).thenReturn(List.of(member(ModelFunction.EVALUATOR_ARBITER,
        "qwen3.8-flash")));

    var view = service.read();

    assertThat(view.members()).extracting(EvaluationTeamReadService.Slot::function).containsExactly(
        ModelFunction.EVALUATOR, ModelFunction.EVALUATOR_B, ModelFunction.EVALUATOR_ARBITER,
        ModelFunction.CALIBRATION_COPILOT);
    assertThat(view.members().get(0).assigned()).isNull();
    assertThat(view.members().get(2).assigned().modelId()).isEqualTo("qwen3.8-flash");
    assertThat(view.warning()).isNull();
  }

  @Test
  void warnsWhenTheSecondEvaluatorIsOfTheSameFamilyAsThePrincipal() {
    when(port.read(EvaluationTeamReadService.TEAM)).thenReturn(List.of(
        member(ModelFunction.EVALUATOR, "gpt-6"), member(ModelFunction.EVALUATOR_B, "gpt-6-luna")));

    assertThat(service.read().warning().code()).isEqualTo(AssignmentWarning.SAME_FAMILY);
  }

  @Test
  void doesNotWarnWithDifferentFamiliesOrWhenOneOfThemIsMissing() {
    when(port.read(EvaluationTeamReadService.TEAM)).thenReturn(List.of(
        member(ModelFunction.EVALUATOR, "deepseek-v4.1-flash"), member(ModelFunction.EVALUATOR_B, "gpt-6-luna")));
    assertThat(service.read().warning()).isNull();

    when(port.read(EvaluationTeamReadService.TEAM)).thenReturn(List.of(member(ModelFunction.EVALUATOR_B, "gpt-6")));
    assertThat(service.read().warning()).isNull();
  }

  @Test
  void theCopilotIsNeverComparedAgainstThePrincipal() {
    when(port.read(EvaluationTeamReadService.TEAM)).thenReturn(List.of(
        member(ModelFunction.EVALUATOR, "gpt-6"), member(ModelFunction.CALIBRATION_COPILOT, "gpt-6-luna")));

    assertThat(service.read().warning()).isNull();
  }
}
