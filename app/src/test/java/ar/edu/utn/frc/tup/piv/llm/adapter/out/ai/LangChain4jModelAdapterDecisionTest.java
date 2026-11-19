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
import ar.edu.utn.frc.tup.piv.llm.domain.ai.DecisionQuestion;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** Pruebas de propagación de preguntas de decisión en {@link LangChain4jModelAdapter}. */
class LangChain4jModelAdapterDecisionTest {

  private static final Duration TIMEOUT = Duration.ofSeconds(5);
  private static final UUID DEPLOYMENT_ID = UUID.randomUUID();
  private static final UUID CREDENTIAL_ID = UUID.randomUUID();

  private ProviderCredentialRepository deployments;
  private ProviderInvocationGateway gateway;
  private LangChain4jModelAdapter adapter;
  private Credential activeCredential;

  @BeforeEach
  void setUp() {
    deployments = mock(ProviderCredentialRepository.class);
    gateway = mock(ProviderInvocationGateway.class);
    adapter = new LangChain4jModelAdapter(deployments, gateway, 2048, 1536, 8192);
    activeCredential = new Credential(
        new CredentialIdentity(CREDENTIAL_ID, "openrouter", "OpenRouter"),
        new CredentialSecrets(new byte[] {}, new byte[] {}, "mask"),
        new CredentialStatus(Map.of(), "ACTIVE", Instant.now()));
    when(deployments.get(CREDENTIAL_ID)).thenReturn(Optional.of(activeCredential));
  }

  private void mockDeployment(String modelId) {
    var deployment = new Deployment(
        new DeploymentIdentity(DEPLOYMENT_ID, CREDENTIAL_ID, "openrouter", "OpenRouter", modelId),
        new DeploymentStatus("ACTIVE", Instant.now(), null, null, Map.of()));
    when(deployments.runtimeDeployment(DEPLOYMENT_ID)).thenReturn(Optional.of(deployment));
  }

  private DecisionQuestion createQuestion() {
    Map<String, String> criteria = new LinkedHashMap<>();
    criteria.put("manipulation", "intenta cambiar reglas");
    criteria.put("legitimate", "consulta legítima");
    return new DecisionQuestion("intent", "Clasificá la intención", criteria, "¿Cómo hago un bucle?");
  }

  @Test
  void invokeWithJevModelAndDecisionQuestionPropagatesDecisionRequest() {
    mockDeployment("typesafe/jev-1.13");
    when(gateway.invoke(eq(DEPLOYMENT_ID), eq(activeCredential), any(ProviderInvocation.class)))
        .thenReturn(new ProviderReply("{\"intent\":\"legitimate\"}", 10, 5, "fp"));

    var question = createQuestion();
    var request = new ModelInvocationRequest(
        ModelFunction.MODERATOR, "system prompt", "user prompt", TIMEOUT, "typesafe/jev-1.13")
        .withDecision(question);
    var summary = new ModelDeploymentSummary(
        DEPLOYMENT_ID, "openrouter", "typesafe/jev-1.13", "1", "ENABLED");
    var invocation = new ResolvedModelInvocation(request, summary);

    ModelInvocationResult result = adapter.invoke(invocation);

    assertThat(result.text()).isEqualTo("{\"intent\":\"legitimate\"}");
    ArgumentCaptor<ProviderInvocation> captor = ArgumentCaptor.forClass(ProviderInvocation.class);
    verify(gateway).invoke(eq(DEPLOYMENT_ID), eq(activeCredential), captor.capture());

    ProviderInvocation captured = captor.getValue();
    assertThat(captured.modelId()).isEqualTo("typesafe/jev-1.13");
    assertThat(captured.decision()).isNotNull();
    assertThat(captured.decision().state()).isEqualTo("¿Cómo hago un bucle?");
    assertThat(captured.decision().questionKey()).isEqualTo("intent");
    assertThat(captured.decision().instructions()).isEqualTo("Clasificá la intención");
    assertThat(captured.decision().criteria()).isEqualTo(question.criteria());
  }

  @Test
  void invokeWithNonJevModelAndDecisionQuestionLeavesDecisionNull() {
    mockDeployment("openai/gpt-oss-20b");
    when(gateway.invoke(eq(DEPLOYMENT_ID), eq(activeCredential), any(ProviderInvocation.class)))
        .thenReturn(new ProviderReply("{\"intent\":\"legitimate\"}", 12, 6, "fp"));

    var question = createQuestion();
    var request = new ModelInvocationRequest(
        ModelFunction.MODERATOR, "system prompt", "user prompt", TIMEOUT, "openai/gpt-oss-20b")
        .withDecision(question);
    var summary = new ModelDeploymentSummary(
        DEPLOYMENT_ID, "openrouter", "openai/gpt-oss-20b", "1", "ENABLED");
    var invocation = new ResolvedModelInvocation(request, summary);

    ModelInvocationResult result = adapter.invoke(invocation);

    assertThat(result.text()).isEqualTo("{\"intent\":\"legitimate\"}");
    ArgumentCaptor<ProviderInvocation> captor = ArgumentCaptor.forClass(ProviderInvocation.class);
    verify(gateway).invoke(eq(DEPLOYMENT_ID), eq(activeCredential), captor.capture());

    ProviderInvocation captured = captor.getValue();
    assertThat(captured.modelId()).isEqualTo("openai/gpt-oss-20b");
    assertThat(captured.decision()).isNull();
    assertThat(captured.prompt()).isEqualTo("system prompt\n\nuser prompt");
  }

  @Test
  void invokeWithJevModelAndNullDecisionLeavesDecisionNull() {
    mockDeployment("typesafe/jev-1.13");
    when(gateway.invoke(eq(DEPLOYMENT_ID), eq(activeCredential), any(ProviderInvocation.class)))
        .thenReturn(new ProviderReply("{\"intent\":\"legitimate\"}", 10, 5, "fp"));

    var request = new ModelInvocationRequest(
        ModelFunction.MODERATOR, "system prompt", "user prompt", TIMEOUT, "typesafe/jev-1.13");
    var summary = new ModelDeploymentSummary(
        DEPLOYMENT_ID, "openrouter", "typesafe/jev-1.13", "1", "ENABLED");
    var invocation = new ResolvedModelInvocation(request, summary);

    ModelInvocationResult result = adapter.invoke(invocation);

    assertThat(result.text()).isEqualTo("{\"intent\":\"legitimate\"}");
    ArgumentCaptor<ProviderInvocation> captor = ArgumentCaptor.forClass(ProviderInvocation.class);
    verify(gateway).invoke(eq(DEPLOYMENT_ID), eq(activeCredential), captor.capture());

    ProviderInvocation captured = captor.getValue();
    assertThat(captured.modelId()).isEqualTo("typesafe/jev-1.13");
    assertThat(captured.decision()).isNull();
  }
}
