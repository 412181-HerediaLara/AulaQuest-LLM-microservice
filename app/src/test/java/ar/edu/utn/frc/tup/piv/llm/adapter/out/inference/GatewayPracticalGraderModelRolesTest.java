package ar.edu.utn.frc.tup.piv.llm.adapter.out.inference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelConfigRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ModelDeploymentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ResolvedModelInvocation;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceKey;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ChatMessage;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The grader sends its messages with their roles; the flattened texts stay as they were. */
class GatewayPracticalGraderModelRolesTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID DEPLOYMENT = UUID.randomUUID();
  private static final InferenceKey KEY = new InferenceKey("practical-challenge-service", COURSE, UUID.randomUUID());

  @Test
  void theMessagesTravelWithTheirRolesAndOrderAndTheLegacyTextsAreUnchanged() {
    var configs = mock(FunctionModelConfigRepository.class);
    var deployments = mock(ModelDeploymentRepository.class);
    var executor = mock(GatewayExecutor.class);
    var usage = mock(GatewayUsageLog.class);
    var port = mock(ModelInvocationPort.class);
    when(configs.find(ModelFunction.PRACTICAL_GRADER, COURSE))
        .thenReturn(Optional.of(new FunctionModelConfigRepository.Config(DEPLOYMENT, true)));
    when(deployments.byId(DEPLOYMENT))
        .thenReturn(Optional.of(new ModelDeploymentSummary(DEPLOYMENT, "FAKE", "m", "v1", "ENABLED")));
    when(usage.costOf(eq("fake"), eq("m"), anyInt(), anyInt())).thenReturn(BigDecimal.ONE);
    var seen = new ArrayList<ResolvedModelInvocation>();
    when(port.invoke(any(ResolvedModelInvocation.class))).thenAnswer(call -> {
      seen.add(call.getArgument(0));
      return new ModelInvocationResult("{}", "fake", "m", 3, 2);
    });
    when(executor.run(any())).thenAnswer(call -> ((GatewayExecutor.Spec<?>) call.getArgument(0)).call().get());
    var model = new GatewayPracticalGraderModel(configs, deployments, port, executor, usage,
        new PracticalInferenceLimits(10, Duration.ofSeconds(5)));
    var payload = new InferenceOperation.Payload(List.of(new InferenceOperation.Message("system", "rules"),
        new InferenceOperation.Message("user", "first"), new InferenceOperation.Message("assistant", "answer"),
        new InferenceOperation.Message("user", "second")), "{}", null, null, BigDecimal.ZERO, null);

    model.invoke(KEY, payload);

    var request = seen.get(0).request();
    assertThat(request.systemPrompt()).isEqualTo("rules");
    assertThat(request.userPrompt()).isEqualTo("first\n\nsecond");
    assertThat(request.conversation().messages()).extracting(ChatMessage::role).containsExactly(
        ChatMessage.Role.SYSTEM, ChatMessage.Role.USER, ChatMessage.Role.ASSISTANT, ChatMessage.Role.USER);
    assertThat(request.conversation().messages()).extracting(ChatMessage::text)
        .containsExactly("rules", "first", "answer", "second");
    assertThat(request.conversation().tools()).isEmpty();
  }
}
