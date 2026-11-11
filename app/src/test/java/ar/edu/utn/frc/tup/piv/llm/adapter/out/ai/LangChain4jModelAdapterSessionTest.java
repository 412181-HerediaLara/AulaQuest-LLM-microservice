package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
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
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.ProviderSessionScope;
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
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** The tutor conversation id reaches the provider invocation through the session scope. */
class LangChain4jModelAdapterSessionTest {
  private final ProviderCredentialRepository deployments = mock(ProviderCredentialRepository.class);
  private final ProviderInvocationGateway gateway = mock(ProviderInvocationGateway.class);
  private final UUID deploymentId = UUID.randomUUID();
  private final UUID conversationId = UUID.randomUUID();
  private LangChain4jModelAdapter adapter;

  @BeforeEach
  void setUp() {
    UUID credentialId = UUID.randomUUID();
    var deployment = new Deployment(
        new DeploymentIdentity(deploymentId, credentialId, "openai-compatible", "API", "m"),
        new DeploymentStatus("ACTIVE", Instant.now(), null, null, Map.of()));
    when(deployments.runtimeDeployment(deploymentId)).thenReturn(Optional.of(deployment));
    when(deployments.forId(deploymentId)).thenReturn(Optional.of(deployment));
    when(deployments.get(credentialId)).thenReturn(Optional.of(new Credential(
        new CredentialIdentity(credentialId, "openai-compatible", "API"),
        new CredentialSecrets(new byte[] {}, new byte[] {}, "mask"),
        new CredentialStatus(Map.of(), "ACTIVE", Instant.now()))));
    adapter = new LangChain4jModelAdapter(deployments, gateway, 2048, 1536, 8192);
  }

  private ResolvedModelInvocation tutorRequest(AssistantConversation conversation) {
    var request = new ModelInvocationRequest(ModelFunction.TUTOR, "rules", "question", Duration.ofSeconds(5));
    if (conversation != null) {
      request = request.withConversation(conversation);
    }
    return new ResolvedModelInvocation(request,
        new ModelDeploymentSummary(deploymentId, "openai-compatible", "m", "1", "ENABLED"));
  }

  private ProviderInvocation sentByInvoke() {
    ArgumentCaptor<ProviderInvocation> sent = ArgumentCaptor.forClass(ProviderInvocation.class);
    verify(gateway).invoke(eq(deploymentId), any(Credential.class), sent.capture());
    return sent.getValue();
  }

  @Test
  void invokeInsideTheScopeCarriesTheDerivedSessionId() {
    when(gateway.invoke(eq(deploymentId), any(Credential.class), any(ProviderInvocation.class)))
        .thenReturn(new ProviderReply("hi", 5, 7, "fp"));

    ProviderSessionScope.with(conversationId, () -> adapter.invoke(tutorRequest(null)));

    assertThat(sentByInvoke().sessionId())
        .isNotNull().isNotEqualTo(conversationId.toString())
        .isEqualTo(ProviderSessionScope.with(conversationId, ProviderSessionScope::current));
  }

  @Test
  void invokeOutsideTheScopeHasNoSession() {
    when(gateway.invoke(eq(deploymentId), any(Credential.class), any(ProviderInvocation.class)))
        .thenReturn(new ProviderReply("hi", 5, 7, "fp"));

    adapter.invoke(tutorRequest(null));

    assertThat(sentByInvoke().sessionId()).isNull();
  }

  @Test
  void streamInsideTheScopeCarriesTheDerivedSessionId() {
    var listener = new ProviderStreamListener() { };
    var control = new StreamControl();
    var streaming = new AssistantStreaming(() -> new AssistantStreaming.Attempt(listener, control));
    var conversation = new AssistantConversation(List.of(ChatMessage.user("q")), List.of(), streaming);
    when(gateway.stream(eq(deploymentId), any(Credential.class), any(ProviderInvocation.class), eq(listener),
        eq(control))).thenReturn(new ProviderReply("hi", 5, 7, "fp"));

    ProviderSessionScope.with(conversationId, () -> adapter.invoke(tutorRequest(conversation)));

    ArgumentCaptor<ProviderInvocation> sent = ArgumentCaptor.forClass(ProviderInvocation.class);
    verify(gateway).stream(eq(deploymentId), any(Credential.class), sent.capture(), eq(listener), eq(control));
    assertThat(sent.getValue().sessionId())
        .isEqualTo(ProviderSessionScope.with(conversationId, ProviderSessionScope::current));
  }
}
