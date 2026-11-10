package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository.Deployment;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository.DeploymentIdentity;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository.DeploymentStatus;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.Credential;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialSecrets;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialStatus;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ResolvedModelInvocation;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AssistantConversation;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AssistantStreaming;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationRequest;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ChatMessage;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderStreamListener;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.StreamControl;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ToolCall;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;

/** Conversations, streaming and the prompt-cache hit through the model adapter. */
class LangChain4jModelAdapterConversationTest {
  private final ProviderCredentialRepository deployments = mock(ProviderCredentialRepository.class);
  private final ProviderInvocationGateway gateway = mock(ProviderInvocationGateway.class);
  private final UUID deploymentId = UUID.randomUUID();
  private LangChain4jModelAdapter adapter;

  @BeforeEach
  void setUp() {
    UUID credentialId = UUID.randomUUID();
    var deployment = new Deployment(
        new DeploymentIdentity(deploymentId, credentialId, "anthropic", "API", "claude"),
        new DeploymentStatus("ACTIVE", Instant.now(), null, null, Map.of()));
    when(deployments.runtimeDeployment(deploymentId)).thenReturn(Optional.of(deployment));
    when(deployments.forId(deploymentId)).thenReturn(Optional.of(deployment));
    when(deployments.get(credentialId)).thenReturn(Optional.of(new Credential(
        new CredentialIdentity(credentialId, "anthropic", "API"),
        new CredentialSecrets(new byte[] {}, new byte[] {}, "mask"),
        new CredentialStatus(Map.of(), "ACTIVE", Instant.now()))));
    adapter = new LangChain4jModelAdapter(deployments, gateway, 2048, 1536, 8192);
  }

  private ResolvedModelInvocation invocation(AssistantConversation conversation) {
    var request = new ModelInvocationRequest(ModelFunction.TUTOR, "system", "user", Duration.ofSeconds(5))
        .withConversation(conversation);
    return new ResolvedModelInvocation(request,
        new ModelDeploymentSummary(deploymentId, "anthropic", "claude", "1", "ENABLED"));
  }

  private static ProviderReply replyWithCache(List<ToolCall> calls) {
    return new ProviderReply("hi", 100, 7, "fp", new ProviderReply.ReportedUsage(100, 7, null, 40, 0),
        calls.isEmpty() ? ProviderReply.FinishReason.STOP : ProviderReply.FinishReason.TOOL_USE, calls);
  }

  @Test
  void aConversationGoesToTheProviderByRolesAndReportsTheCacheHit() {
    var conversation = new AssistantConversation(List.of(ChatMessage.system("rules"), ChatMessage.user("q")), List.of());
    when(gateway.invoke(eq(deploymentId), any(Credential.class), any(ProviderInvocation.class)))
        .thenReturn(replyWithCache(List.of()));

    var result = adapter.invoke(invocation(conversation));

    ArgumentCaptor<ProviderInvocation> sent = ArgumentCaptor.forClass(ProviderInvocation.class);
    verify(gateway).invoke(eq(deploymentId), any(Credential.class), sent.capture());
    assertThat(sent.getValue().messages()).extracting(ChatMessage::role)
        .containsExactly(ChatMessage.Role.SYSTEM, ChatMessage.Role.USER);
    assertThat(result.completion().cachedTokens()).isEqualTo(40);
  }

  @Test
  void aStreamedConversationUsesTheStreamPathAndCarriesToolCallsAndCache() {
    var attempts = new AtomicInteger();
    var listener = new ProviderStreamListener() { };
    var control = new StreamControl();
    var streaming = new AssistantStreaming(() -> {
      attempts.incrementAndGet();
      return new AssistantStreaming.Attempt(listener, control);
    });
    var conversation = new AssistantConversation(List.of(ChatMessage.user("q")), List.of(), streaming);
    var call = new ToolCall("c1", "apply_patch", "{}");
    when(gateway.stream(eq(deploymentId), any(Credential.class), any(ProviderInvocation.class), eq(listener),
        eq(control))).thenReturn(replyWithCache(List.of(call)));

    var result = adapter.invoke(invocation(conversation));

    assertThat(attempts.get()).isEqualTo(1);
    assertThat(result.toolCalls()).containsExactly(call);
    assertThat(result.completion().cachedTokens()).isEqualTo(40);
    verify(gateway, never()).invoke(any(UUID.class), any(Credential.class), any(ProviderInvocation.class));
  }

  @Test
  void aReplyWithoutCacheInformationLeavesNothingBehind() {
    var conversation = new AssistantConversation(List.of(ChatMessage.user("q")), List.of());
    when(gateway.invoke(eq(deploymentId), any(Credential.class), any(ProviderInvocation.class)))
        .thenReturn(new ProviderReply("hi", 5, 7, "fp"));

    var result = adapter.invoke(invocation(conversation));

    assertThat(result.completion().cachedTokens()).isNull();
  }

  @Test
  void theTutorKeepsSystemAndUserRolesWithTheSameLegacyPrompt() {
    when(gateway.invoke(eq(deploymentId), any(Credential.class), any(ProviderInvocation.class)))
        .thenReturn(new ProviderReply("hi", 5, 7, "fp"));
    var request = new ModelInvocationRequest(ModelFunction.TUTOR, "rules", "question", Duration.ofSeconds(5));

    adapter.invoke(new ResolvedModelInvocation(request,
        new ModelDeploymentSummary(deploymentId, "anthropic", "claude", "1", "ENABLED")));

    ArgumentCaptor<ProviderInvocation> sent = ArgumentCaptor.forClass(ProviderInvocation.class);
    verify(gateway).invoke(eq(deploymentId), any(Credential.class), sent.capture());
    assertThat(sent.getValue().prompt()).isEqualTo("rules\n\nquestion");
    assertThat(sent.getValue().messages()).extracting(ChatMessage::role)
        .containsExactly(ChatMessage.Role.SYSTEM, ChatMessage.Role.USER);
    assertThat(sent.getValue().systemText()).isEqualTo("rules");
    assertThat(sent.getValue().messages().get(1).text()).isEqualTo("question");
  }

  @ParameterizedTest
  @EnumSource(value = ModelFunction.class, names = {"EVALUATOR", "MODERATOR", "GENERATOR", "PRACTICAL_GRADER",
      "AUTHORING", "AGENT"})
  void aRequestWithoutConversationOutsideTheTutorSendsTheSinglePromptOfDevelop(ModelFunction function) {
    when(gateway.invoke(eq(deploymentId), any(Credential.class), any(ProviderInvocation.class)))
        .thenReturn(new ProviderReply("{}", 5, 7, "fp"));
    var request = new ModelInvocationRequest(function, "rules", "question", Duration.ofSeconds(5));

    adapter.invoke(new ResolvedModelInvocation(request,
        new ModelDeploymentSummary(deploymentId, "anthropic", "claude", "1", "ENABLED")));

    ArgumentCaptor<ProviderInvocation> sent = ArgumentCaptor.forClass(ProviderInvocation.class);
    verify(gateway).invoke(eq(deploymentId), any(Credential.class), sent.capture());
    assertThat(sent.getValue().prompt()).isEqualTo("rules\n\nquestion");
    assertThat(sent.getValue().messages()).isNull();
    assertThat(sent.getValue().tools()).isEmpty();
  }
}
