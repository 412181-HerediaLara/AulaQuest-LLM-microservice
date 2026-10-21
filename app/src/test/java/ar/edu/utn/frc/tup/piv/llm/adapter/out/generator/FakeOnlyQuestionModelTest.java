package ar.edu.utn.frc.tup.piv.llm.adapter.out.generator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelConfigRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ModelDeploymentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.QuestionModelPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class FakeOnlyQuestionModelTest {

  private static final UUID DEPLOYMENT_ID = UUID.fromString("00000000-0000-0000-0000-0000000000aa");
  private static final ModelInvocationResult REPLY =
      new ModelInvocationResult("{\"type\":\"OPEN_ANSWER\"}", "fake", "fake-generator", 10, 5);

  private final FunctionModelConfigRepository configs = mock(FunctionModelConfigRepository.class);
  private final ModelDeploymentRepository deployments = mock(ModelDeploymentRepository.class);
  private final QuestionModelPort delegate = mock(QuestionModelPort.class);
  private final FakeOnlyQuestionModel model =
      new FakeOnlyQuestionModel(configs, deployments, delegate);

  private void assign(String provider) {
    when(configs.find(ModelFunction.GENERATOR))
        .thenReturn(Optional.of(new FunctionModelConfigRepository.Config(DEPLOYMENT_ID, true)));
    when(deployments.byId(DEPLOYMENT_ID))
        .thenReturn(
            Optional.of(
                new ModelDeploymentSummary(
                    DEPLOYMENT_ID, provider, "fake-generator", "1", "ENABLED")));
  }

  @Test
  void delegatesWhenTheAssignedDeploymentIsFake() {
    assign("fake");
    when(delegate.ask("system", "user")).thenReturn(REPLY);

    assertThat(model.ask("system", "user")).isSameAs(REPLY);
  }

  @Test
  void acceptsTheProviderKeyInAnyCase() {
    assign("Fake");
    when(delegate.ask("system", "user")).thenReturn(REPLY);

    assertThat(model.ask("system", "user")).isSameAs(REPLY);
  }

  @Test
  void refusesAnyOtherProviderWithoutCallingTheGateway() {
    assign("groq");

    assertThatThrownBy(() -> model.ask("system", "user"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("producer=demo")
        .hasMessageContaining("fake")
        .hasMessageContaining("groq");
    verify(delegate, never()).ask(anyString(), anyString());
  }

  @Test
  void refusesADeploymentWithoutProvider() {
    assign(null);

    assertThatThrownBy(() -> model.ask("system", "user"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("producer=demo");
    verify(delegate, never()).ask(anyString(), anyString());
  }

  @Test
  void failsWhenTheGeneratorFunctionHasNoAssignment() {
    when(configs.find(ModelFunction.GENERATOR)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> model.ask("system", "user"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("no tiene modelo asignado");
    verify(delegate, never()).ask(anyString(), anyString());
  }

  @Test
  void failsWhenTheAssignedDeploymentNoLongerExists() {
    when(configs.find(ModelFunction.GENERATOR))
        .thenReturn(Optional.of(new FunctionModelConfigRepository.Config(DEPLOYMENT_ID, true)));
    when(deployments.byId(DEPLOYMENT_ID)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> model.ask("system", "user"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("ya no existe");
    verify(delegate, never()).ask(anyString(), anyString());
  }
}
