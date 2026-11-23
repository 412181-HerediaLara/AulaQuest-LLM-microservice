package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.Credential;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialSecrets;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialStatus;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.configuration.ProviderRuntimeProperties;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ToolCall;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class ToolCallingProbeAdapterTest {
  private final UUID deploymentId = UUID.randomUUID();
  private final UUID credentialId = UUID.randomUUID();
  private ProviderCredentialRepository repository;
  private ProviderInvocationGateway gateway;
  private ToolCallingProbeAdapter adapter;

  @BeforeEach
  void setUp() {
    repository = mock(ProviderCredentialRepository.class);
    gateway = mock(ProviderInvocationGateway.class);
    adapter = new ToolCallingProbeAdapter(repository, gateway, GatewayExecutor.disabled(),
        new ProviderRuntimeProperties(512), new ObjectMapper());
    when(repository.inRequestOrganization(credentialId)).thenReturn(true);
    when(repository.runtimeDeployment(deploymentId)).thenReturn(Optional.of(
        new ProviderCredentialRepository.Deployment(
            new ProviderCredentialRepository.DeploymentIdentity(
                deploymentId, credentialId, "openai-compatible", "key", "deepseek-v4.1-flash"),
            new ProviderCredentialRepository.DeploymentStatus("CANDIDATE", Instant.now(), null, null, Map.of()))));
    when(repository.get(credentialId)).thenReturn(Optional.of(credential("ACTIVE")));
  }

  private Credential credential(String state) {
    return new Credential(new CredentialIdentity(credentialId, "openai-compatible", "key"),
        new CredentialSecrets(new byte[] {1}, new byte[] {2}, "xxxx"),
        new CredentialStatus(Map.of(), state, Instant.now()));
  }

  private void answer(ProviderReply reply) {
    when(gateway.invoke(any(UUID.class), any(Credential.class), any(ProviderInvocation.class))).thenReturn(reply);
  }

  private static ProviderReply reply(String text, ToolCall... calls) {
    return new ProviderReply(text, 1, 1, null, new ProviderReply.ReportedUsage(1, 1),
        ProviderReply.FinishReason.TOOL_USE, List.of(calls));
  }

  @Test
  void aStructuredCallToTheProbeToolVerifies() {
    answer(reply("", new ToolCall("call_1", "record_check", "{\"value\":\"ok\"}")));

    var outcome = adapter.probe(deploymentId).orElseThrow();

    assertThat(outcome.verified()).isTrue();
    assertThat(outcome.reason()).isNull();
    var sent = ArgumentCaptor.forClass(ProviderInvocation.class);
    verify(gateway).invoke(any(UUID.class), any(Credential.class), sent.capture());
    assertThat(sent.getValue().modelId()).isEqualTo("deepseek-v4.1-flash");
    assertThat(sent.getValue().tools()).singleElement()
        .satisfies(tool -> assertThat(tool.name()).isEqualTo("record_check"));
  }

  @Test
  void theFingerprintIsTakenBeforeTheCallAndTravelsWithTheOutcome() {
    when(repository.fingerprint(deploymentId)).thenReturn("before");
    when(gateway.invoke(any(UUID.class), any(Credential.class), any(ProviderInvocation.class))).thenAnswer(call -> {
      // An admin saves another configuration while the provider is answering.
      when(repository.fingerprint(deploymentId)).thenReturn("after");
      return reply("", new ToolCall("call_1", "record_check", "{\"value\":\"ok\"}"));
    });

    var outcome = adapter.probe(deploymentId).orElseThrow();

    assertThat(outcome.verified()).isTrue();
    assertThat(outcome.fingerprint()).isEqualTo("before");
  }

  @Test
  void textOnlyWrongToolAndBadArgumentsDoNotVerify() {
    answer(reply("I would call the tool"));
    assertThat(adapter.probe(deploymentId).orElseThrow().reason()).isEqualTo("NO_TOOL_CALL");

    answer(reply("", new ToolCall("c", "other_tool", "{}")));
    assertThat(adapter.probe(deploymentId).orElseThrow().reason()).isEqualTo("WRONG_TOOL");

    answer(reply("", new ToolCall("c", "record_check", "[1]")));
    assertThat(adapter.probe(deploymentId).orElseThrow().reason()).isEqualTo("INVALID_ARGUMENTS");

    answer(reply("", new ToolCall("c", "record_check", "{}")));
    assertThat(adapter.probe(deploymentId).orElseThrow().reason()).isEqualTo("INVALID_ARGUMENTS");

    answer(reply("", new ToolCall("c", "record_check", "{\"value\":null}")));
    assertThat(adapter.probe(deploymentId).orElseThrow().reason()).isEqualTo("INVALID_ARGUMENTS");

    answer(reply("", new ToolCall("c", "record_check", "{\"value\":5}")));
    assertThat(adapter.probe(deploymentId).orElseThrow().reason()).isEqualTo("INVALID_ARGUMENTS");

    answer(reply("", new ToolCall("c", "record_check", "{not json")));
    var outcome = adapter.probe(deploymentId).orElseThrow();
    assertThat(outcome.verified()).isFalse();
    assertThat(outcome.reason()).isEqualTo("INVALID_ARGUMENTS");
  }

  @Test
  void anUnknownForeignOrInactiveDeploymentIsNotProbed() {
    assertThat(adapter.probe(UUID.randomUUID())).isEmpty();

    when(repository.inRequestOrganization(credentialId)).thenReturn(false);
    assertThat(adapter.probe(deploymentId)).isEmpty();

    when(repository.inRequestOrganization(credentialId)).thenReturn(true);
    when(repository.get(credentialId)).thenReturn(Optional.of(credential("REVOKED")));
    assertThat(adapter.probe(deploymentId)).isEmpty();
    verify(gateway, never()).invoke(any(UUID.class), any(Credential.class), any(ProviderInvocation.class));
  }
}
