package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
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
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationRequest;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ResponseFormat;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** Solo una invocación con esquema pide salida estructurada al proveedor. */
class LangChain4jModelAdapterResponseFormatTest {
  private static final Duration TIMEOUT = Duration.ofSeconds(5);
  private static final String SCHEMA = "{\"type\":\"object\"}";

  private final ProviderCredentialRepository deployments = mock(ProviderCredentialRepository.class);
  private final ProviderInvocationGateway gateway = mock(ProviderInvocationGateway.class);
  private final UUID deploymentId = UUID.randomUUID();

  private LangChain4jModelAdapter adapter() {
    UUID credentialId = UUID.randomUUID();
    var deployment = new Deployment(
        new DeploymentIdentity(deploymentId, credentialId, "gemini", "API", "gemini-3.5-flash-lite"),
        new DeploymentStatus("ACTIVE", Instant.now(), null, null, Map.of()));
    when(deployments.forId(deploymentId)).thenReturn(Optional.of(deployment));
    when(deployments.runtimeDeployment(deploymentId)).thenReturn(Optional.of(deployment));
    when(deployments.get(credentialId)).thenReturn(Optional.of(new Credential(
        new CredentialIdentity(credentialId, "gemini", "API"),
        new CredentialSecrets(new byte[] {}, new byte[] {}, "mask"),
        new CredentialStatus(Map.of(), "ACTIVE", Instant.now()))));
    var reply = new ProviderReply("{}", 1, 1, "fp");
    when(gateway.invoke(eq(deploymentId), any(Credential.class), any(ProviderInvocation.class)))
        .thenReturn(reply);
    when(gateway.invoke(eq(deploymentId), any(Credential.class), any(ProviderInvocation.class),
        any(ResponseFormat.class))).thenReturn(reply);
    return new LangChain4jModelAdapter(deployments, gateway, 2048, 2048, 8192);
  }

  private ResolvedModelInvocation invocation(ModelFunction function, String schema) {
    var request = new ModelInvocationRequest(function, "system", "user", TIMEOUT, "gemini-3.5-flash-lite", false);
    return new ResolvedModelInvocation(request,
        new ModelDeploymentSummary(deploymentId, "gemini", "gemini-3.5-flash-lite", "1", "ENABLED"),
        null, null, 1024, schema);
  }

  @Test
  void aSchemaIsSentToTheProviderAsTheResponseFormat() {
    adapter().invoke(invocation(ModelFunction.PRACTICAL_GRADER, SCHEMA));

    var format = ArgumentCaptor.forClass(ResponseFormat.class);
    verify(gateway).invoke(eq(deploymentId), any(Credential.class), any(ProviderInvocation.class),
        format.capture());
    assertThat(format.getValue().jsonSchema()).isEqualTo(SCHEMA);
  }

  @Test
  void theIntentClassifierDoesNotAskForReasoningFromAModelThatIsNotGptOss() {
    var adapter = adapter();
    adapter.invoke(invocation(ModelFunction.MODERATOR, null));
    adapter.invoke(invocation(ModelFunction.TUTOR, null));

    var sent = ArgumentCaptor.forClass(ProviderInvocation.class);
    verify(gateway, times(2)).invoke(eq(deploymentId), any(Credential.class), sent.capture());
    assertThat(sent.getAllValues()).extracting(value -> value.settings().reasoningEffort())
        .containsExactly(null, null);
  }

  @Test
  void theAttemptEvaluatorNeverAsksForReasoningEffort() {
    var adapter = adapter();
    adapter.invoke(invocation(ModelFunction.EVALUATOR, null));

    var sent = ArgumentCaptor.forClass(ProviderInvocation.class);
    verify(gateway).invoke(eq(deploymentId), any(Credential.class), sent.capture());
    assertThat(sent.getValue().settings().reasoningEffort()).isNull();
  }

  @Test
  void withoutASchemaNothingIsSent() {
    var adapter = adapter();
    adapter.invoke(invocation(ModelFunction.TUTOR, null));
    adapter.invoke(invocation(ModelFunction.EVALUATOR, null));

    verify(gateway, never()).invoke(any(), any(Credential.class), any(ProviderInvocation.class),
        any(ResponseFormat.class));
  }
}
