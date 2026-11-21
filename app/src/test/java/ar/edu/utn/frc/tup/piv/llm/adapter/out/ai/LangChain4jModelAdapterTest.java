package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.Credential;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialSecrets;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialStatus;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository.Deployment;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository.DeploymentIdentity;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository.DeploymentStatus;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.OperationDeadline;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ResolvedModelInvocation;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ResolvedDeploymentUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.ModelRun;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.InvocationDeadlineExceededException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class LangChain4jModelAdapterTest {

  private static final Duration TIMEOUT = Duration.ofSeconds(5);
  private static final int EVALUATOR_TOKENS = 2048;
  /** Tope por defecto del corrector de prácticos: el del evaluador sin configurar. */
  private static final int PRACTICAL_DEFAULT_TOKENS = 8192;
  private static final int GENERATOR_TOKENS = 1536;
  private static final int AUTHORING_TOKENS = 8192;
  private static final ModelInvocationRequest REQUEST =
      new ModelInvocationRequest(ModelFunction.TUTOR, "system", "user", TIMEOUT);

  private static Deployment deployment(UUID deploymentId, UUID credentialId, String state) {
    return new Deployment(
        new DeploymentIdentity(deploymentId, credentialId, "openai", "API", "gpt-4o-mini"),
        new DeploymentStatus(state, Instant.now(), null, null, Map.of()));
  }

  @Test
  void invokeUsesTheResolvedDeploymentAndCredential() {
    var deployments = mock(ProviderCredentialRepository.class);
    var gateway = mock(ProviderInvocationGateway.class);
    UUID deploymentId = UUID.randomUUID();
    UUID credentialId = UUID.randomUUID();
    when(deployments.runtimeDeployment(deploymentId))
        .thenReturn(Optional.of(deployment(deploymentId, credentialId, "ACTIVE")));
    when(deployments.get(credentialId))
        .thenReturn(
            Optional.of(
                new Credential(
        new CredentialIdentity(credentialId, "openai", "API"),
        new CredentialSecrets(new byte[] {}, new byte[] {}, "mask"),
        new CredentialStatus(Map.of(), "ACTIVE", Instant.now()))));
    when(gateway.invoke(eq(deploymentId), any(Credential.class), any(ProviderInvocation.class)))
        .thenReturn(new ProviderReply("respuesta", 5, 7, "fp"));
    var adapter = new LangChain4jModelAdapter(deployments, gateway, EVALUATOR_TOKENS, GENERATOR_TOKENS, AUTHORING_TOKENS);

    ModelInvocationResult result = adapter.invoke(invocation(deploymentId));

    assertThat(result.text()).isEqualTo("respuesta");
    assertThat(result.provider()).isEqualTo("openai");
    assertThat(result.model()).isEqualTo("gpt-4o-mini");
    assertThat(result.inputTokens()).isEqualTo(5);
    assertThat(result.outputTokens()).isEqualTo(7);
    org.mockito.Mockito.verify(gateway)
        .invoke(
            eq(deploymentId), any(Credential.class),
            argThat(request -> "gpt-4o-mini".equals(request.modelId())
                && "system\n\nuser".equals(request.prompt())
                && TIMEOUT.equals(request.effectiveTimeout())));
  }

  private static Credential credential(UUID id, Map<String, String> configuration) {
    return new Credential(new CredentialIdentity(id, "openai-compatible", "API"),
        new CredentialSecrets(new byte[] {}, new byte[] {}, "mask"),
        new CredentialStatus(configuration, "ACTIVE", Instant.now()));
  }

  // Devuelve la credencial con la que el adaptador llamó al gateway.
  private static Credential credentialSentWhenAStudentKeyIsUsed(Map<String, String> ownerConfiguration) {
    var deployments = mock(ProviderCredentialRepository.class);
    var gateway = mock(ProviderInvocationGateway.class);
    UUID deploymentId = UUID.randomUUID();
    UUID ownerCredentialId = UUID.randomUUID();
    UUID studentCredentialId = UUID.randomUUID();
    when(deployments.runtimeDeployment(deploymentId))
        .thenReturn(Optional.of(deployment(deploymentId, ownerCredentialId, "ACTIVE")));
    when(deployments.get(ownerCredentialId)).thenReturn(Optional.of(credential(ownerCredentialId, ownerConfiguration)));
    when(deployments.get(studentCredentialId)).thenReturn(Optional.of(
        credential(studentCredentialId, Map.of("baseUrl", "https://opencode.ai/inference/go/openai/v1"))));
    when(gateway.invoke(eq(deploymentId), any(Credential.class), any(ProviderInvocation.class)))
        .thenReturn(new ProviderReply("respuesta", 5, 7, "fp"));
    var adapter = new LangChain4jModelAdapter(deployments, gateway, EVALUATOR_TOKENS, GENERATOR_TOKENS, AUTHORING_TOKENS);

    adapter.invoke(invocation(deploymentId).withCredential(studentCredentialId));

    var sent = ArgumentCaptor.forClass(Credential.class);
    verify(gateway).invoke(eq(deploymentId), sent.capture(), any(ProviderInvocation.class));
    return sent.getValue();
  }

  @Test
  void aStudentKeyIsSentWithTheSessionHeaderTheAdminDeclaredOnTheDeployment() {
    Credential sent = credentialSentWhenAStudentKeyIsUsed(
        Map.of("baseUrl", "https://opencode.ai/inference/go/openai/v1", "sessionHeader", "x-opencode-session"));

    assertThat(sent.configuration()).containsEntry("sessionHeader", "x-opencode-session")
        .containsEntry("baseUrl", "https://opencode.ai/inference/go/openai/v1").hasSize(2);
  }

  @Test
  void aStudentKeyKeepsItsConfigurationWhenTheDeploymentDeclaresNoSessionHeader() {
    Credential sent = credentialSentWhenAStudentKeyIsUsed(Map.of("baseUrl", "https://api.groq.com/openai/v1"));

    assertThat(sent.configuration()).containsOnlyKeys("baseUrl");
  }

  @Test
  void invokeRequiresTheDeploymentToBeAvailable() {
    var deployments = mock(ProviderCredentialRepository.class);
    var gateway = mock(ProviderInvocationGateway.class);
    UUID deploymentId = UUID.randomUUID();
    when(deployments.runtimeDeployment(deploymentId)).thenReturn(Optional.empty());
    var adapter = new LangChain4jModelAdapter(deployments, gateway, EVALUATOR_TOKENS, GENERATOR_TOKENS, AUTHORING_TOKENS);

    assertThatThrownBy(() -> adapter.invoke(invocation(deploymentId)))
        .isInstanceOf(ModelUnavailableException.class)
        .hasMessageContaining("deployment resuelto")
        .isInstanceOfSatisfying(ResolvedDeploymentUnavailableException.class, failure -> {
          assertThat(failure.reason()).isEqualTo(ResolvedDeploymentUnavailableException.Reason.DEPLOYMENT_MISSING);
          assertThat(failure.deploymentId()).isEqualTo(deploymentId);
        });
  }

  @Test
  void invokeRequiresAnActiveCredentialForTheDeployment() {
    var deployments = mock(ProviderCredentialRepository.class);
    var gateway = mock(ProviderInvocationGateway.class);
    UUID deploymentId = UUID.randomUUID();
    UUID credentialId = UUID.randomUUID();
    when(deployments.runtimeDeployment(deploymentId))
        .thenReturn(Optional.of(deployment(deploymentId, credentialId, "ACTIVE")));
    when(deployments.get(credentialId))
        .thenReturn(
            Optional.of(
                new Credential(
        new CredentialIdentity(credentialId, "openai", "API"),
        new CredentialSecrets(new byte[] {}, new byte[] {}, "mask"),
        new CredentialStatus(Map.of(), "DISABLED", Instant.now()))));
    var adapter = new LangChain4jModelAdapter(deployments, gateway, EVALUATOR_TOKENS, GENERATOR_TOKENS, AUTHORING_TOKENS);

    assertThatThrownBy(() -> adapter.invoke(invocation(deploymentId)))
        .isInstanceOf(ModelUnavailableException.class)
        .hasMessageContaining("no está activa")
        .isInstanceOfSatisfying(ResolvedDeploymentUnavailableException.class, failure ->
            assertThat(failure.reason()).isEqualTo(ResolvedDeploymentUnavailableException.Reason.CREDENTIAL_INACTIVE));
  }

  @Test
  void exposesTheDeploymentSelectedIdentity() {
    var adapter =
        new LangChain4jModelAdapter(
            mock(ProviderCredentialRepository.class),
            mock(ProviderInvocationGateway.class), EVALUATOR_TOKENS, GENERATOR_TOKENS,
            AUTHORING_TOKENS);

    assertThat(adapter.provider()).isEqualTo("deployment-selected");
    assertThat(adapter.model()).isEqualTo("deployment-selected");
  }

  @Test
  void contextualInvocationStopsBeforeProviderWhenLessThanOneMillisecondRemains() {
    var deployments = mock(ProviderCredentialRepository.class);
    var gateway = mock(ProviderInvocationGateway.class);
    UUID deploymentId = UUID.randomUUID();
    activeDeployment(deployments, deploymentId);
    var invocation = new ResolvedModelInvocation(REQUEST,
        new ModelDeploymentSummary(deploymentId, "openai", "gpt-4o-mini", "1", "ENABLED"),
        (OperationDeadline) () -> Duration.ofNanos(999_999));

    var adapter =
        new LangChain4jModelAdapter(
            deployments, gateway, EVALUATOR_TOKENS, GENERATOR_TOKENS, AUTHORING_TOKENS);

    assertThatThrownBy(() -> adapter.invoke(invocation))
        .isInstanceOf(InvocationDeadlineExceededException.class);
    verifyNoInteractions(gateway);
  }

  @Test
  void contextualInvocationPassesRemainingTimeAndRetryOwnership() {
    var deployments = mock(ProviderCredentialRepository.class);
    var gateway = mock(ProviderInvocationGateway.class);
    UUID deploymentId = UUID.randomUUID();
    activeDeployment(deployments, deploymentId);
    when(gateway.invoke(eq(deploymentId), any(Credential.class), any(ProviderInvocation.class)))
        .thenReturn(new ProviderReply("respuesta", 5, 7, "fp"));
    var request = new ModelInvocationRequest(ModelFunction.TUTOR, "system", "user", TIMEOUT,
        "gpt-4o-mini", false);
    var invocation = new ResolvedModelInvocation(request,
        new ModelDeploymentSummary(deploymentId, "openai", "gpt-4o-mini", "1", "ENABLED"),
        (OperationDeadline) () -> Duration.ofMillis(400));

    var adapter =
        new LangChain4jModelAdapter(
            deployments, gateway, EVALUATOR_TOKENS, GENERATOR_TOKENS, AUTHORING_TOKENS);

    assertThat(adapter.invoke(invocation).text())
        .isEqualTo("respuesta");
    var captured = ArgumentCaptor.forClass(ProviderInvocation.class);
    verify(gateway).invoke(eq(deploymentId), any(Credential.class), captured.capture());
    assertThat(captured.getValue().effectiveTimeout()).isEqualTo(Duration.ofMillis(400));
    assertThat(captured.getValue().providerRetriesAllowed()).isFalse();
  }

  @Test
  void nonTutorInvocationUsesTheRuntimeLookupThatIgnoresTheCalibrationArchive() {
    var deployments = mock(ProviderCredentialRepository.class);
    var gateway = mock(ProviderInvocationGateway.class);
    UUID deploymentId = UUID.randomUUID();
    UUID credentialId = UUID.randomUUID();
    when(deployments.runtimeDeployment(deploymentId))
        .thenReturn(Optional.of(deployment(deploymentId, credentialId, "ACTIVE")));
    when(deployments.get(credentialId)).thenReturn(Optional.of(new Credential(
        new CredentialIdentity(credentialId, "openai", "API"),
        new CredentialSecrets(new byte[] {}, new byte[] {}, "mask"),
        new CredentialStatus(Map.of(), "ACTIVE", Instant.now()))));
    when(gateway.invoke(eq(deploymentId), any(Credential.class), any(ProviderInvocation.class)))
        .thenReturn(new ProviderReply("respuesta", 5, 7, "fp"));
    var request = new ModelInvocationRequest(ModelFunction.GENERATOR, "system", "user", TIMEOUT);
    var invocation = new ResolvedModelInvocation(request,
        new ModelDeploymentSummary(deploymentId, "openai", "gpt-4o-mini", "1", "ENABLED"));

    var adapter =
        new LangChain4jModelAdapter(
            deployments, gateway, EVALUATOR_TOKENS, GENERATOR_TOKENS, AUTHORING_TOKENS);

    assertThat(adapter.invoke(invocation).text())
        .isEqualTo("respuesta");

    // Un evaluador o un generador fijado en un candidato archivado sigue respondiendo: el
    // archivado es de la calibración, no del runtime.
    verify(deployments).runtimeDeployment(deploymentId);
  }


  @Test
  void noContextInvocationHonorsDisabledSdkRetriesAndKeepsPartialUsage() {
    var deployments = mock(ProviderCredentialRepository.class);
    var gateway = mock(ProviderInvocationGateway.class);
    UUID deploymentId = UUID.randomUUID();
    activeDeployment(deployments, deploymentId);
    when(gateway.invoke(eq(deploymentId), any(Credential.class), any(ProviderInvocation.class))).thenReturn(
        new ProviderReply("respuesta", 5, 0, null, new ProviderReply.ReportedUsage(5, null)));
    var request = new ModelInvocationRequest(ModelFunction.TUTOR, "system", "user", TIMEOUT, "gpt-4o-mini", false);
    var invocation = new ResolvedModelInvocation(request,
        new ModelDeploymentSummary(deploymentId, "openai", "gpt-4o-mini", "1", "ENABLED"));
    var adapter =
        new LangChain4jModelAdapter(
            deployments, gateway, EVALUATOR_TOKENS, GENERATOR_TOKENS, AUTHORING_TOKENS);
    var result = adapter.invoke(invocation);
    assertThat(result.inputTokens()).isEqualTo(5);
    assertThat(result.outputTokens()).isNull();
    var captured = ArgumentCaptor.forClass(ProviderInvocation.class);
    verify(gateway).invoke(eq(deploymentId), any(Credential.class), captured.capture());
    assertThat(captured.getValue().providerRetriesAllowed()).isFalse();
  }

  @Test
  void absentProviderUsageStaysUnknownInRuntimeResult() {
    var deployments = mock(ProviderCredentialRepository.class);
    var gateway = mock(ProviderInvocationGateway.class);
    UUID deploymentId = UUID.randomUUID();
    activeDeployment(deployments, deploymentId);
    when(gateway.invoke(eq(deploymentId), any(Credential.class), any(ProviderInvocation.class)))
        .thenReturn(new ProviderReply("respuesta", 0, 0, null, new ProviderReply.ReportedUsage(null, null)));
    var adapter =
        new LangChain4jModelAdapter(
            deployments, gateway, EVALUATOR_TOKENS, GENERATOR_TOKENS, AUTHORING_TOKENS);
    var result = adapter.invoke(invocation(deploymentId));
    assertThat(result.inputTokens()).isNull();
    assertThat(result.outputTokens()).isNull();
  }

  @Test
  void evaluatorInvocationSendsTheConfiguredOutputTokenCap() {
    assertThat(sentMaxOutputTokens(ModelFunction.EVALUATOR)).isEqualTo(EVALUATOR_TOKENS);
  }

  @Test
  void tutorAndTheOtherFunctionsKeepTheDefaultOutputTokenCap() {
    assertThat(sentMaxOutputTokens(ModelFunction.TUTOR)).isEqualTo(512);
    assertThat(sentMaxOutputTokens(ModelFunction.MODERATOR)).isEqualTo(512);
  }

  @Test
  void generatorInvocationSendsItsOwnConfiguredOutputTokenCap() {
    assertThat(sentMaxOutputTokens(ModelFunction.GENERATOR)).isEqualTo(GENERATOR_TOKENS);
  }

  @Test
  void authoringInvocationSendsItsOwnConfiguredOutputTokenCap() {
    assertThat(sentMaxOutputTokens(ModelFunction.AUTHORING)).isEqualTo(AUTHORING_TOKENS);
  }

  @Test
  void rejectsANonPositiveEvaluatorCap() {
    assertThatThrownBy(() -> new LangChain4jModelAdapter(mock(ProviderCredentialRepository.class),
        mock(ProviderInvocationGateway.class), 0, GENERATOR_TOKENS, AUTHORING_TOKENS))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("llm.evaluation.max-output-tokens");
  }

  @Test
  void rejectsANonPositiveGeneratorCap() {
    assertThatThrownBy(() -> new LangChain4jModelAdapter(mock(ProviderCredentialRepository.class),
        mock(ProviderInvocationGateway.class), EVALUATOR_TOKENS, 0, AUTHORING_TOKENS))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("llm.generator.max-output-tokens");
  }

  @Test
  void rejectsANonPositiveAuthoringCap() {
    assertThatThrownBy(() -> new LangChain4jModelAdapter(mock(ProviderCredentialRepository.class),
        mock(ProviderInvocationGateway.class), EVALUATOR_TOKENS, GENERATOR_TOKENS, 0))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("llm.authoring.max-output-tokens");
  }

  @Test
  void aRequestedOutputCapLowerThanTheFunctionCapIsSentToTheProvider() {
    var request = new ModelInvocationRequest(ModelFunction.PRACTICAL_GRADER, "system", "user", TIMEOUT,
        "gpt-4o-mini", false);

    assertThat(sentMaxOutputTokens(request, 100)).isEqualTo(100);
  }

  @Test
  void aRequestedOutputCapCannotExceedTheFunctionCap() {
    var request = new ModelInvocationRequest(ModelFunction.PRACTICAL_GRADER, "system", "user", TIMEOUT,
        "gpt-4o-mini", false);

    assertThat(sentMaxOutputTokens(request, PRACTICAL_DEFAULT_TOKENS + 1)).isEqualTo(PRACTICAL_DEFAULT_TOKENS);
  }

  @Test
  void anExplicitOverrideIgnoresTheFunctionCap() {
    var request = new ModelInvocationRequest(ModelFunction.TUTOR, "system", "user", TIMEOUT,
        "gpt-4o-mini", false);

    assertThat(sentMaxOutputTokens(request, null, 2048)).isEqualTo(2048);
  }

  @Test
  void aNonPositiveOverrideIsRejected() {
    var request = new ModelInvocationRequest(ModelFunction.TUTOR, "system", "user", TIMEOUT);

    assertThatThrownBy(() -> new ResolvedModelInvocation(request,
        new ModelDeploymentSummary(UUID.randomUUID(), "openai", "gpt-4o-mini", "1", "ENABLED"),
        null, null, 0))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("outputCapOverride");
  }

  @Test
  void onlyTheEvaluatorAndThePracticalGraderAskTheProviderForStructuredJson() {
    for (ModelFunction function : new ModelFunction[] {ModelFunction.EVALUATOR, ModelFunction.PRACTICAL_GRADER}) {
      assertThat(call(function, new ProviderReply("{}", 5, 7, "fp")).sent().settings().structuredJson())
          .as(function.name()).isTrue();
    }
    for (ModelFunction function : new ModelFunction[] {
        ModelFunction.TUTOR, ModelFunction.GENERATOR, ModelFunction.AUTHORING, ModelFunction.AGENT}) {
      assertThat(call(function, new ProviderReply("{}", 5, 7, "fp")).sent().settings().structuredJson())
          .as(function.name()).isFalse();
    }
  }

  @Test
  void theFinishReasonAndReasoningTokensReachTheResult() {
    var usage = new ProviderReply.ReportedUsage(5, 47, 40);
    var cut = call(ModelFunction.EVALUATOR,
        new ProviderReply("{", 5, 47, "fp", usage, ProviderReply.FinishReason.LENGTH)).result();

    assertThat(cut.completion().finish()).isEqualTo(ModelRun.FinishReason.LENGTH);
    assertThat(cut.completion().reasoningTokens()).isEqualTo(40);
    assertThat(cut.outputTokens()).isEqualTo(47);
    assertThat(cut.truncated()).isTrue();
    assertThat(finishOf(ProviderReply.FinishReason.STOP)).isEqualTo(ModelRun.FinishReason.STOP);
    assertThat(finishOf(ProviderReply.FinishReason.BLOCKED)).isEqualTo(ModelRun.FinishReason.CONTENT_FILTER);
    assertThat(finishOf(ProviderReply.FinishReason.UNKNOWN)).isNull();
    assertThat(call(ModelFunction.EVALUATOR, new ProviderReply("{}", 5, 7, "fp")).result().completion())
        .isEqualTo(ModelInvocationResult.Completion.UNKNOWN);
  }

  private static ModelRun.FinishReason finishOf(ProviderReply.FinishReason reason) {
    var reply = new ProviderReply("{}", 5, 7, "fp", new ProviderReply.ReportedUsage(5, 7), reason);
    return call(ModelFunction.EVALUATOR, reply).result().completion().finish();
  }

  private record Call(ProviderInvocation sent, ModelInvocationResult result) { }

  private static Call call(ModelFunction function, ProviderReply reply) {
    var deployments = mock(ProviderCredentialRepository.class);
    var gateway = mock(ProviderInvocationGateway.class);
    UUID deploymentId = UUID.randomUUID();
    activeDeployment(deployments, deploymentId);
    when(gateway.invoke(eq(deploymentId), any(Credential.class), any(ProviderInvocation.class))).thenReturn(reply);
    var result = new LangChain4jModelAdapter(
        deployments, gateway, EVALUATOR_TOKENS, GENERATOR_TOKENS, AUTHORING_TOKENS).invoke(
        new ResolvedModelInvocation(new ModelInvocationRequest(function, "system", "user", TIMEOUT),
            new ModelDeploymentSummary(deploymentId, "gemini", "gemini-3.5-flash-lite", "1", "ENABLED")));
    var captured = ArgumentCaptor.forClass(ProviderInvocation.class);
    verify(gateway).invoke(eq(deploymentId), any(Credential.class), captured.capture());
    return new Call(captured.getValue(), result);
  }

  private static int sentMaxOutputTokens(ModelFunction function) {
    return sentMaxOutputTokens(new ModelInvocationRequest(function, "system", "user", TIMEOUT), null, null);
  }

  private static int sentMaxOutputTokens(ModelInvocationRequest request, Integer maxOutputTokens) {
    return sentMaxOutputTokens(request, maxOutputTokens, null);
  }

  private static int sentMaxOutputTokens(
      ModelInvocationRequest request, Integer maxOutputTokens, Integer outputCapOverride) {
    var deployments = mock(ProviderCredentialRepository.class);
    var gateway = mock(ProviderInvocationGateway.class);
    UUID deploymentId = UUID.randomUUID();
    activeDeployment(deployments, deploymentId);
    when(gateway.invoke(eq(deploymentId), any(Credential.class), any(ProviderInvocation.class)))
        .thenReturn(new ProviderReply("respuesta", 5, 7, "fp"));
    new LangChain4jModelAdapter(
        deployments, gateway, EVALUATOR_TOKENS, GENERATOR_TOKENS, AUTHORING_TOKENS).invoke(
        new ResolvedModelInvocation(request,
            new ModelDeploymentSummary(deploymentId, "openai", "gpt-4o-mini", "1", "ENABLED"),
            null, maxOutputTokens, outputCapOverride));
    var captured = ArgumentCaptor.forClass(ProviderInvocation.class);
    verify(gateway).invoke(eq(deploymentId), any(Credential.class), captured.capture());
    return captured.getValue().settings().maxOutputTokens();
  }

  private static void activeDeployment(ProviderCredentialRepository deployments, UUID deploymentId) {
    UUID credentialId = UUID.randomUUID();
    when(deployments.runtimeDeployment(deploymentId))
        .thenReturn(Optional.of(deployment(deploymentId, credentialId, "ACTIVE")));
    when(deployments.get(credentialId))
        .thenReturn(Optional.of(new Credential(
            new CredentialIdentity(credentialId, "openai", "API"),
            new CredentialSecrets(new byte[] {}, new byte[] {}, "mask"),
            new CredentialStatus(Map.of(), "ACTIVE", Instant.now()))));
  }

  private static ResolvedModelInvocation invocation(UUID deploymentId) {
    return new ResolvedModelInvocation(
        REQUEST, new ModelDeploymentSummary(deploymentId, "openai", "gpt-4o-mini", "1", "ENABLED"));
  }
}
