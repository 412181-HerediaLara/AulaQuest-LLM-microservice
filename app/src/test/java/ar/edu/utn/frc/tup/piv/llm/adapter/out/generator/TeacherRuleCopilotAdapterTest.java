package ar.edu.utn.frc.tup.piv.llm.adapter.out.generator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verify;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluatorRulesPort.FrozenRule;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.TeacherRuleProposalPort.Request;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class TeacherRuleCopilotAdapterTest {
  @Test
  void returnsOnlyConflictsThatExistAmongApprovedRules() {
    UUID id = UUID.randomUUID();
    var gateway = mock(GatewayEvaluatorAuthoringModel.class);
    when(gateway.forFunction(ModelFunction.CALIBRATION_COPILOT)).thenReturn(gateway);
    when(gateway.ask(anyString(), anyString())).thenReturn(new ModelInvocationResult(
        "{\"criterion\":\"Valorar autonomía\",\"dimension\":null,\"conflicts\":[\"" + id + "\"]}", "fake", "test"));
    var adapter = new TeacherRuleCopilotAdapter(gateway, new ObjectMapper());
    var request = new Request(UUID.randomUUID(), UUID.randomUUID(), "[]", Map.of("clarity", 50), Map.of("clarity", 50),
        List.of(new FrozenRule(id, null, "Priorizar autonomía")));
    assertThat(adapter.propose(request).conflicts()).containsExactly(id);
    var payload = ArgumentCaptor.forClass(String.class);
    verify(gateway).ask(anyString(), payload.capture());
    assertThat(payload.getValue()).doesNotContain(request.teacherId().toString())
        .doesNotContain(request.courseId().toString());
  }

  @Test
  void acceptsTheCheckedCriterionEchoedWithOtherQuotesAndSpacing() {
    UUID id = UUID.randomUUID();
    var request = new Request(UUID.randomUUID(), UUID.randomUUID(), "[]", Map.of("clarity", 50),
        Map.of("clarity", 50), List.of(new FrozenRule(id, null, "Priorizar autonomía")));
    var adapter = adapterAnswering("{\"criterion\":\"  Valorar la \\u201Cautonom\\u00EDa\\u201D\\n del  alumno\","
        + "\"dimension\":null,\"conflicts\":[\"" + id + "\"]}");
    assertThat(adapter.contradictions(request, "Valorar la \"autonomía\" del alumno")).containsExactly(id);
  }

  @Test
  void rejectsACheckThatRewritesTheCriterion() {
    var request = new Request(UUID.randomUUID(), UUID.randomUUID(), "[]", Map.of("clarity", 50),
        Map.of("clarity", 50), List.of());
    var adapter = adapterAnswering("{\"criterion\":\"Valorar el resultado\",\"dimension\":null,\"conflicts\":[]}");
    assertThatThrownBy(() -> adapter.contradictions(request, "Valorar la autonomía"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  private static TeacherRuleCopilotAdapter adapterAnswering(String json) {
    var gateway = mock(GatewayEvaluatorAuthoringModel.class);
    when(gateway.forFunction(ModelFunction.CALIBRATION_COPILOT)).thenReturn(gateway);
    when(gateway.ask(anyString(), anyString())).thenReturn(new ModelInvocationResult(json, "fake", "test"));
    return new TeacherRuleCopilotAdapter(gateway, new ObjectMapper());
  }

  @Test
  void rejectsInventedConflicts() {
    var gateway = mock(GatewayEvaluatorAuthoringModel.class);
    when(gateway.forFunction(ModelFunction.CALIBRATION_COPILOT)).thenReturn(gateway);
    when(gateway.ask(anyString(), anyString())).thenReturn(new ModelInvocationResult(
        "{\"criterion\":\"Criterio\",\"dimension\":null,\"conflicts\":[\"" + UUID.randomUUID() + "\"]}",
        "fake", "test"));
    var adapter = new TeacherRuleCopilotAdapter(gateway, new ObjectMapper());
    var request = new Request(UUID.randomUUID(), UUID.randomUUID(), "[]", Map.of("clarity", 50), Map.of("clarity", 50), List.of());
    assertThatThrownBy(() -> adapter.propose(request)).isInstanceOf(IllegalArgumentException.class);
  }
}
