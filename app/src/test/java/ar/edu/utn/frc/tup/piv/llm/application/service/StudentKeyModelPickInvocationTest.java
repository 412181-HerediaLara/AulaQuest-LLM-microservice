package ar.edu.utn.frc.tup.piv.llm.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FunctionModelAssignmentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelDeploymentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ResolvedModelInvocation;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.RoutingObservability;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.TutorRoutingDependencies;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AssistantConversation;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ChatMessage;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** Un despliegue de Codex sin credencial del sistema se invoca con la key del alumno. */
class StudentKeyModelPickInvocationTest {
  private static final UUID ORGANIZATION = UUID.randomUUID();
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID STUDENT = UUID.randomUUID();
  private static final UUID DEPLOYMENT = UUID.randomUUID();
  private static final UUID STUDENT_CREDENTIAL = UUID.randomUUID();

  private final FunctionModelAssignmentPort configs = mock(FunctionModelAssignmentPort.class);
  private final ModelDeploymentPort deployments = mock(ModelDeploymentPort.class);
  private final ModelInvocationPort adapter = mock(ModelInvocationPort.class);
  private final ModelCandidateChainPort chains = mock(ModelCandidateChainPort.class);
  private final CandidateEligibilityService eligibility = mock(CandidateEligibilityService.class);
  private final RoutingObservability observability = mock(RoutingObservability.class);
  private final ModelInvocationService service = ModelInvocationServiceTestFactory.create(configs, deployments,
      List.of(adapter), GatewayExecutor.disabled(),
      new TutorRoutingDependencies(chains, eligibility, observability));
  private final CallerIdentity actor = CallerIdentity.ofUser(STUDENT, "request", null);

  @Test
  void invokesACodexCatalogDeploymentWithTheStudentCredential() {
    when(deployments.byId(DEPLOYMENT)).thenReturn(Optional.of(new ModelDeploymentSummary(DEPLOYMENT,
        "chatgpt-codex", "gpt-5.6-luna", "gpt-5.6-luna", "ENABLED")));
    when(adapter.invoke(any(ResolvedModelInvocation.class)))
        .thenReturn(new ModelInvocationResult("ok", "chatgpt-codex", "gpt-5.6-luna"));

    var conversation = new AssistantConversation(List.of(ChatMessage.user("hola")), List.of());
    var result = AiCallScope.with(new AiCallAttribution(AiCallDomain.ASSISTANT, COURSE, STUDENT),
        () -> service.invokeAssistantWithStudentKey(ModelFunction.CODE_AGENT, conversation,
            new ModelInvocationService.StepLimits(Duration.ofSeconds(1), null), actor,
            new ModelInvocationService.StudentCall(STUDENT_CREDENTIAL, DEPLOYMENT)));

    assertThat(result.text()).isEqualTo("ok");
    ArgumentCaptor<ResolvedModelInvocation> invocation = ArgumentCaptor.forClass(ResolvedModelInvocation.class);
    verify(adapter).invoke(invocation.capture());
    assertThat(invocation.getValue().deployment().provider()).isEqualTo("chatgpt-codex");
    assertThat(invocation.getValue().credentialId()).isEqualTo(STUDENT_CREDENTIAL);
    verify(deployments, never()).credentialOf(any());
  }
}
