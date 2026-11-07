package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ProviderCredentialController.ChatRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ProviderCredentialController.CreateCredential;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ProviderCredentialController.CreateDeployment;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.provider.CredentialSummaryResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.provider.DeploymentResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.provider.ModelDescriptorResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.EncryptedSecretService;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.EncryptedSecretService.EncryptedSecret;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.ProviderInvocationGateway;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.ProviderRegistry;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.Credential;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialSecrets;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort.CredentialStatus;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository.Deployment;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository.DeploymentIdentity;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository.DeploymentStatus;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository.Usage;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.configuration.ProviderRuntimeProperties;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.AiProviderAdapter;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ModelDescriptor;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCapabilities;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderDescriptor;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

class ProviderCredentialControllerCoverageTest {

  private record Harness(
      ProviderCredentialController controller,
      ProviderCredentialRepository repository,
      EncryptedSecretService crypto,
      ProviderRegistry registry,
      ProviderInvocationGateway gateway,
      GoldenSetAuthorization auth,
      EvaluatorModelEvents events,
      ObjectMapper json,
      ar.edu.utn.frc.tup.piv.llm.application.service.ProviderCredentialAdminService adminService) {
    static Harness build() {
      return build(new ObjectMapper());
    }

    static Harness build(ObjectMapper json) {
      ProviderCredentialRepository repository = mock(ProviderCredentialRepository.class);
      when(repository.inRequestOrganization(any())).thenReturn(true);
      // Las rutas por candidato primero comprueban que exista y sea de la organización.
      when(repository.runtimeDeployment(any())).thenReturn(Optional.of(activeDeployment(UUID.randomUUID())));
      EncryptedSecretService crypto = mock(EncryptedSecretService.class);
      ProviderRegistry registry = mock(ProviderRegistry.class);
      ProviderInvocationGateway gateway = mock(ProviderInvocationGateway.class);
      GoldenSetAuthorization auth = mock(GoldenSetAuthorization.class);
      EvaluatorModelEvents events = mock(EvaluatorModelEvents.class);
      var admin = mock(ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialAdminRepository.class);
      var adminService = mock(ar.edu.utn.frc.tup.piv.llm.application.service.ProviderCredentialAdminService.class);
      when(auth.require())
          .thenReturn(new CallerIdentity("admin-service", UUID.randomUUID(), "req-1", null));
      var controller =
          new ProviderCredentialController(
              new ProviderCredentialController.ProviderStack(
                  repository,
                  new ar.edu.utn.frc.tup.piv.llm.application.service.ProviderCredentialService(
                      repository,
                      admin,
                      new ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.LocalEncryptedSecretStore(crypto, json),
                      registry),
                  registry,
                  gateway,
                  adminService),
              new ProviderRuntimeProperties(512),
              auth,
              events,
              ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor.disabled(),
              mock(ar.edu.utn.frc.tup.piv.llm.application.service.AiCredentialFundsService.class));
      return new Harness(
          controller, repository, crypto, registry, gateway, auth, events, json, adminService);
    }
  }

  private static ProviderCapabilities capabilities() {
    return new ProviderCapabilities(true, true, true, false, false, false, false, false);
  }

  private static AiProviderAdapter adapter(String key) {
    AiProviderAdapter adapter = mock(AiProviderAdapter.class);
    when(adapter.descriptor())
        .thenReturn(new ProviderDescriptor(key, key, "1.0", List.of(), capabilities()));
    return adapter;
  }

  private static Credential activeCredential() {
    return new Credential(
        new CredentialIdentity(UUID.randomUUID(), "openai", "API OpenAI"),
        new CredentialSecrets(new byte[] {1}, new byte[] {2}, "•••• total"),
        new CredentialStatus(Map.of("baseUrl", "x"), "ACTIVE", Instant.now()));
  }

  private static Deployment activeDeployment(UUID credentialId) {
    return new Deployment(
        new DeploymentIdentity(UUID.randomUUID(), credentialId, "openai", "API OpenAI", "gpt-4o-mini"),
        new DeploymentStatus("ACTIVE", Instant.now(), 1, Instant.now(), Map.of("x", "y")));
  }

  private static DeploymentResponse expectedDeployment(Deployment deployment) {
    return new DeploymentResponse(
        deployment.id(),
        deployment.credentialId(),
        deployment.providerKey(),
        deployment.credentialName(),
        deployment.modelId(),
        deployment.state(),
        deployment.createdAt(),
        deployment.candidateSlot(),
        deployment.chatVerifiedAt(),
        deployment.capabilities());
  }

  @Test
  void providersServesTheHumanAdminWithTheHumanRuleInsteadOfTheServiceOne() {
    var h = Harness.build();
    when(h.auth().isHumanCaller()).thenReturn(true);
    when(h.registry().descriptors()).thenReturn(List.of());

    h.controller().providers();

    verify(h.auth()).requirePermittedAccount();
    verify(h.auth(), never()).require();
  }

  @Test
  void providersReturnsRegistryDescriptors() {
    var h = Harness.build();
    when(h.registry().descriptors())
        .thenReturn(
            List.of(new ProviderDescriptor("openai", "OpenAI", "1.0", List.of(), capabilities())));

    var page = h.controller().providers();

    assertThat(page.items()).hasSize(1);
    assertThat(page.items().get(0).key()).isEqualTo("openai");
  }

  @Test
  void credentialsReturnsPersistedSummaries() {
    var h = Harness.build();
    var summary =
        new ProviderCredentialRepository.CredentialSummary(
            new ProviderCredentialPort.CredentialIdentity(UUID.randomUUID(), "openai", "API OpenAI"),
            new ProviderCredentialRepository.CredentialSummaryDetails(
                Map.of("baseUrl", "x"), "•••• total", "ACTIVE", Instant.now()));
    when(h.repository().list()).thenReturn(List.of(summary));

    var page = h.controller().credentials();

    assertThat(page.items())
        .extracting(CredentialSummaryResponse::providerKey)
        .containsExactly("openai");
  }

  @Test
  void createPersistsAnEncryptedCredential() {
    var h = Harness.build();
    AiProviderAdapter provider = adapter("openai");
    Credential saved = activeCredential();
    when(h.registry().required("openai")).thenReturn(provider);
    when(h.crypto().encrypt(anyString()))
        .thenReturn(new EncryptedSecret("enc".getBytes(), new byte[] {7}));
    when(h.repository().create(any(ProviderCredentialPort.StoredCredential.class), any()))
        .thenReturn(saved);

    var result =
        h.controller()
            .create(
                new CreateCredential(
                    "openai", "API OpenAI", Map.of("baseUrl", "x"), Map.of("apiKey", "k")));

    assertThat(result.providerKey()).isEqualTo("openai");
    assertThat(result.state()).isEqualTo("ACTIVE");
    assertThat(result.mask()).isEqualTo("•••• total");
    verify(h.repository())
        .create(
            org.mockito.ArgumentMatchers.argThat(
                (ProviderCredentialPort.StoredCredential row) ->
                    row.secret() instanceof ar.edu.utn.frc.tup.piv.llm.application.port.out
                            .ProviderSecretStorePort.LocalSecret
                        && row.courseCohortId() == null),
            any());
  }

  @Test
  void createAcceptsNullConfigurationAndSecrets() {
    var h = Harness.build();
    AiProviderAdapter provider = adapter("openai");
    when(h.registry().required("openai")).thenReturn(provider);
    when(h.crypto().encrypt(anyString()))
        .thenReturn(new EncryptedSecret("".getBytes(), new byte[] {}));
    when(h.repository().create(any(ProviderCredentialPort.StoredCredential.class), any()))
        .thenAnswer(
            invocation -> {
              String displayName =
                  invocation.<ProviderCredentialPort.StoredCredential>getArgument(0).name();
              return new ProviderCredentialPort.Credential(
                  new ProviderCredentialPort.CredentialIdentity(
                      UUID.randomUUID(), "openai", displayName),
                  new ProviderCredentialPort.CredentialSecrets(
                      new byte[] {1}, new byte[] {2}, "•••• total"),
                  new ProviderCredentialPort.CredentialStatus(
                      Map.of(), "ACTIVE", Instant.now()));
            });

    var result =
        h.controller().create(new CreateCredential("openai", "solo key ", null, null));

    assertThat(result.displayName()).isEqualTo("solo key");
  }

  @Test
  void createRejectsInvalidSecretsJson() throws Exception {
    ObjectMapper json = mock(ObjectMapper.class);
    var h = Harness.build(json);
    var aiAdapter = adapter("openai");
    when(h.registry().required("openai")).thenReturn(aiAdapter);
    when(json.writeValueAsString(any())).thenThrow(new JsonProcessingException("boom") {});

    assertThatThrownBy(
            () ->
                h.controller()
                    .create(
                        new CreateCredential("openai", "API", Map.of(), Map.of("k", "v"))))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("secrets inválidos");
  }

  @Test
  void disableArchivesTheCredential() {
    var h = Harness.build();
    UUID id = UUID.randomUUID();

    h.controller().disable(id);

    // ADR-027: quitar pasa por la regla de uso y borra la key del Vault.
    verify(h.adminService()).remove(null, id);
  }

  @Test
  void discoverListsProviderModels() {
    var h = Harness.build();
    UUID id = UUID.randomUUID();
    Credential credential = activeCredential();
    AiProviderAdapter provider = adapter("openai");
    when(h.repository().get(id)).thenReturn(Optional.of(credential));
    when(h.registry().required("openai")).thenReturn(provider);
    when(h.gateway().material(credential))
        .thenReturn(new ProviderCredentialMaterial("openai", Map.of(), Map.of()));
    when(provider.discoverModels(any())).thenReturn(List.of(
        new ModelDescriptor("m1", "M1", "r1", capabilities(), Map.of()),
        new ModelDescriptor("m2", "M2", "r1", capabilities(), Map.of())));
    when(h.adminService().discoverable("m1")).thenReturn(true);

    var page = h.controller().discover(id);

    assertThat(page.items()).extracting(ModelDescriptorResponse::modelId).containsExactly("m1");
  }

  @Test
  void discoverRedactsUnexpectedProviderRuntimeFailures() {
    var h = Harness.build();
    UUID id = UUID.randomUUID();
    Credential credential = activeCredential();
    AiProviderAdapter provider = adapter("openai");
    when(h.repository().get(id)).thenReturn(Optional.of(credential));
    when(h.registry().required("openai")).thenReturn(provider);
    when(h.gateway().material(credential))
        .thenReturn(new ProviderCredentialMaterial("openai", Map.of(), Map.of()));
    when(provider.discoverModels(any())).thenThrow(new IllegalStateException("Authorization: secret"));

    assertThatThrownBy(() -> h.controller().discover(id))
        .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException.class)
        .hasMessage("El proveedor no pudo completar la operación")
        .hasMessageNotContaining("secret");
  }

  @Test
  void anotherOrganizationsKeyIsNotFoundOnEveryRouteThatTakesItsId() {
    var h = Harness.build();
    UUID id = UUID.randomUUID();
    when(h.repository().inRequestOrganization(id)).thenReturn(false);

    assertThatThrownBy(() -> h.controller().discover(id))
        .isInstanceOf(ResourceNotFoundException.class).hasMessage("El proveedor no existe");
    assertThatThrownBy(() -> h.controller().testModel(id, new CreateDeployment("model-1", 1)))
        .isInstanceOf(ResourceNotFoundException.class).hasMessage("El proveedor no existe");
    assertThatThrownBy(() -> h.controller().deployment(id, new CreateDeployment("model-1", 1)))
        .isInstanceOf(ResourceNotFoundException.class).hasMessage("El proveedor no existe");

    verify(h.repository(), never()).get(any());
    verifyNoInteractions(h.gateway(), h.registry());
  }

  @Test
  void discoverRequiresAnActiveCredential() {
    var h = Harness.build();
    UUID id = UUID.randomUUID();
    when(h.repository().get(id)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> h.controller().discover(id))
        .isInstanceOfSatisfying(CodedException.class, e -> assertThat(e.code() + ":" + LlmErrorCode.statusOf(e).value()).isEqualTo("LLM_CREDENTIAL_NOT_ACTIVE:409"))
        .hasMessageContaining("no está activa");

    when(h.repository().get(id))
        .thenReturn(
            Optional.of(
                new Credential(
        new CredentialIdentity(id, "openai", "API"),
        new CredentialSecrets(new byte[] {}, new byte[] {}, "mask"),
        new CredentialStatus(Map.of(), "DISABLED", Instant.now()))));

    assertThatThrownBy(() -> h.controller().discover(id))
        .isInstanceOfSatisfying(CodedException.class, e -> assertThat(e.code() + ":" + LlmErrorCode.statusOf(e).value()).isEqualTo("LLM_CREDENTIAL_NOT_ACTIVE:409"))
        .hasMessageContaining("no está activa");
  }

  @Test
  void testModelInvokesTheProviderAndMapsTheReply() {
    var h = Harness.build();
    UUID id = UUID.randomUUID();
    Credential credential = activeCredential();
    when(h.repository().get(id)).thenReturn(Optional.of(credential));
    when(h.gateway().administrativeProbe(any(), any(), any()))
        .thenReturn(new ProviderReply("resp", 7, 3, "fp"));

    var response = h.controller().testModel(id, new CreateDeployment("model-1", 1));

    assertThat(response.text()).isEqualTo("resp");
    assertThat(response.inputTokens()).isEqualTo(7);
    assertThat(response.outputTokens()).isEqualTo(3);
  }

  @Test
  void testModelRedactsUnexpectedProviderRuntimeFailures() {
    var h = Harness.build();
    UUID id = UUID.randomUUID();
    Credential credential = activeCredential();
    when(h.repository().get(id)).thenReturn(Optional.of(credential));
    when(h.gateway().administrativeProbe(any(), any(), any()))
        .thenThrow(new IllegalStateException("Authorization: secret"));

    assertThatThrownBy(() -> h.controller().testModel(id, new CreateDeployment("model-1", 1)))
        .hasMessageNotContaining("secret");
  }

  @Test
  @SuppressWarnings("unchecked")
  void aProviderTimeoutOnTheAdminTestIsAModelUnavailableFailure() {
    var h = Harness.build();
    UUID id = UUID.randomUUID();
    Credential credential = activeCredential();
    when(h.repository().get(id)).thenReturn(Optional.of(credential));
    var executor = mock(GatewayExecutor.class);
    var specs = ArgumentCaptor.forClass(GatewayExecutor.Spec.class);
    when(executor.run(specs.capture())).thenThrow(new IllegalStateException("capturado"));
    var controller =
        new ProviderCredentialController(
            new ProviderCredentialController.ProviderStack(
                h.repository(),
                mock(ar.edu.utn.frc.tup.piv.llm.application.service.ProviderCredentialService.class),
                h.registry(),
                h.gateway(),
                h.adminService()),
            new ProviderRuntimeProperties(512),
            h.auth(),
            h.events(),
            executor,
            mock(ar.edu.utn.frc.tup.piv.llm.application.service.AiCredentialFundsService.class));

    assertThatThrownBy(() -> controller.testModel(id, new CreateDeployment("model-1", 1)))
        .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException.class);

    Throwable timeout = (Throwable) specs.getValue().timeoutFactory().apply("El proveedor no respondió a tiempo");
    assertThat(timeout).isInstanceOf(ModelUnavailableException.class)
        .hasMessage("El proveedor no respondió a tiempo");
  }

  @Test
  void deploymentCreatesACandidate() {
    var h = Harness.build();
    UUID id = UUID.randomUUID();
    Credential credential = activeCredential();
    when(h.repository().get(id)).thenReturn(Optional.of(credential));
    var aiAdapter = adapter("openai");
    when(h.registry().required("openai")).thenReturn(aiAdapter);
    Deployment created = activeDeployment(credential.id());
    when(h.repository().createCandidate(any(), any(), eq(2))).thenReturn(created);

    var result = h.controller().deployment(id, new CreateDeployment("model-1", 2));

    assertThat(result.modelId()).isEqualTo("gpt-4o-mini");
    verify(h.repository()).createCandidate(eq(id), any(ModelDescriptor.class), eq(2));
  }

  @Test
  void deploymentsListsCandidates() {
    var h = Harness.build();
    Deployment deployment = activeDeployment(UUID.randomUUID());
    when(h.repository().deployments()).thenReturn(List.of(deployment));

    var page = h.controller().deployments();

    assertThat(page.items()).extracting(DeploymentResponse::id).containsExactly(deployment.id());
  }

  @Test
  void activeAndCalibrationTargetAllowAbsentValues() {
    var h = Harness.build();
    when(h.repository().active()).thenReturn(Optional.empty());
    when(h.repository().calibrationTarget()).thenReturn(Optional.empty());

    assertThat(h.controller().active().getBody()).isNull();
    assertThat(h.controller().calibrationTarget().getBody()).isNull();

    Deployment deployment = activeDeployment(UUID.randomUUID());
    when(h.repository().active()).thenReturn(Optional.of(deployment));
    when(h.repository().calibrationTarget()).thenReturn(Optional.of(deployment));

    assertThat(h.controller().active().getBody()).isEqualTo(expectedDeployment(deployment));
    assertThat(h.controller().calibrationTarget().getBody())
        .isEqualTo(expectedDeployment(deployment));
  }

  @Test
  void eventsSubscribesThroughTheEmitterHub() {
    var h = Harness.build();
    SseEmitter emitter = new SseEmitter(0L);
    when(h.events().subscribe(null)).thenReturn(emitter);

    assertThat(h.controller().subscribeToEvents()).isSameAs(emitter);
  }

  @Test
  void chatInvokesDeploymentAndRecordsUsage() {
    var h = Harness.build();
    UUID id = UUID.randomUUID();
    Credential credential = activeCredential();
    Deployment deployment = activeDeployment(credential.id());
    when(h.repository().deployment(id)).thenReturn(Optional.of(deployment));
    when(h.repository().get(credential.id())).thenReturn(Optional.of(credential));
    when(h.gateway().invoke(eq(id), any(), any(ProviderInvocation.class)))
        .thenReturn(new ProviderReply("resp", 10, 20, "fp"));

    var response = h.controller().chat(id, new ChatRequest("hola"));

    assertThat(response.text()).isEqualTo("resp");
    verify(h.repository()).recordUsage(id, "ADMIN_TEST", 10, 20);
  }

  @Test
  void chatThrowsWhenTheDeploymentDoesNotExist() {
    var h = Harness.build();
    UUID id = UUID.randomUUID();
    when(h.repository().deployment(id)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> h.controller().chat(id, new ChatRequest("hola")))
        .isInstanceOf(ResourceNotFoundException.class)
        .hasMessage("El modelo no existe");
  }

  @Test
  void streamChatStreamsDeltasAndCompletes() {
    var h = Harness.build();
    UUID id = UUID.randomUUID();
    Credential credential = activeCredential();
    Deployment deployment = activeDeployment(credential.id());
    when(h.repository().deployment(id)).thenReturn(Optional.of(deployment));
    when(h.repository().get(credential.id())).thenReturn(Optional.of(credential));
    doAnswer(
        invocation -> {
          Consumer<String> onDelta = invocation.getArgument(3);
          onDelta.accept("tick");
          return new ProviderReply("resp", 10, 20, "fp");
        })
        .when(h.gateway())
        .stream(eq(id), any(), any(), any());

    SseEmitter emitter = h.controller().streamChat(id, new ChatRequest("hola"));

    assertThat(emitter).isNotNull();
    verify(h.gateway(), timeout(2000)).stream(eq(id), any(), any(), any());
    verify(h.repository(), timeout(2000)).recordUsage(eq(id), eq("ADMIN_TEST"), eq(10), eq(20));
    verify(h.repository(), timeout(2000)).markChatVerified(id);
  }

  @Test
  void streamChatSendsTheErrorEventWhenTheProviderFails() {
    var h = Harness.build();
    UUID id = UUID.randomUUID();
    Credential credential = activeCredential();
    Deployment deployment = activeDeployment(credential.id());
    when(h.repository().deployment(id)).thenReturn(Optional.of(deployment));
    when(h.repository().get(credential.id())).thenReturn(Optional.of(credential));
    doThrow(new RuntimeException("boom")).when(h.gateway()).stream(eq(id), any(), any(), any());

    SseEmitter emitter = h.controller().streamChat(id, new ChatRequest("hola"));

    assertThat(emitter).isNotNull();
    verify(h.gateway(), timeout(2000)).stream(eq(id), any(), any(), any());
    verify(h.repository(), never()).markChatVerified(eq(id));
    verify(h.repository(), never()).recordUsage(eq(id), eq("ADMIN_TEST"), eq(10), eq(20));
  }

  @Test
  void streamingWorkerPreservesAttributionPhysicalOperationAndCorrelation() {
    var h = Harness.build();
    UUID id = UUID.randomUUID();
    var credential = activeCredential();
    when(h.repository().deployment(id)).thenReturn(Optional.of(activeDeployment(credential.id())));
    when(h.repository().get(credential.id())).thenReturn(Optional.of(credential));
    var captured = new java.util.concurrent.atomic.AtomicReference<List<Object>>();
    doAnswer(invocation -> {
      captured.set(List.of(
          ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope.current(),
          ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.GatewayPhysicalScope.currentOperation().id(),
          org.slf4j.MDC.get("requestId"), org.slf4j.MDC.get("traceparent")));
      return new ProviderReply("resp", 10, 20, "fp");
    }).when(h.gateway()).stream(eq(id), any(), any(), any());
    var attribution = new ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution(
        ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain.PLATFORM, UUID.randomUUID(), UUID.randomUUID());
    var previous = org.slf4j.MDC.getCopyOfContextMap();
    try {
      org.slf4j.MDC.put("requestId", "stream-request");
      org.slf4j.MDC.put("traceparent", "stream-trace");
      ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope.with(attribution, () ->
          ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.GatewayPhysicalScope.operation(() -> {
            UUID operation = ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.GatewayPhysicalScope
                .currentOperation().id();
            h.controller().streamChat(id, new ChatRequest("hola"));
            verify(h.repository(), timeout(2000)).markChatVerified(id);
            assertThat(captured.get()).containsExactly(attribution, operation, "stream-request", "stream-trace");
            return null;
          }));
    } finally {
      if (previous == null) {
        org.slf4j.MDC.clear();
      } else {
        org.slf4j.MDC.setContextMap(previous);
      }
    }
  }

  @Test
  void activateDemotesThenPromotesAndNotifies() {
    var h = Harness.build();
    UUID id = UUID.randomUUID();
    Deployment deployment = activeDeployment(UUID.randomUUID());
    when(h.repository().deployment(id)).thenReturn(Optional.of(deployment));

    var result = h.controller().activate(id);

    assertThat(result).isEqualTo(expectedDeployment(deployment));
    verify(h.repository()).activate(id);
    // Sin organización en el contexto del harness: el evento no va a nadie.
    verify(h.events()).activeModelChanged(null, expectedDeployment(deployment));
  }

  // Hasta el PR 3 el evaluador es uno solo: activar o elegir objetivo con el de
  // otra organización en uso lo reemplazaría, y responde 409 sin tocar nada.
  @Test
  void anEvaluatorHeldByAnotherOrganizationIsNotReplaced() {
    var h = Harness.build();
    UUID id = UUID.randomUUID();
    Deployment foreign = activeDeployment(UUID.randomUUID());
    when(h.repository().inRequestOrganization(foreign.credentialId())).thenReturn(false);
    when(h.repository().evaluatorInUse()).thenReturn(List.of(foreign));

    assertThatThrownBy(() -> h.controller().activate(id)).isInstanceOfSatisfying(CodedException.class,
        e -> assertThat(e.code() + ":" + LlmErrorCode.statusOf(e).value()).isEqualTo("CONFLICT:409"));
    assertThatThrownBy(() -> h.controller().selectForCalibration(id)).isInstanceOf(CodedException.class);

    verify(h.repository(), never()).activate(any());
    verify(h.repository(), never()).selectForCalibration(any());
    verifyNoInteractions(h.events());
  }

  @Test
  void aSlotHeldByAnotherOrganizationIsNotArchived() {
    var h = Harness.build();
    Credential credential = activeCredential();
    UUID id = credential.id();
    when(h.repository().get(id)).thenReturn(Optional.of(credential));
    Deployment foreign = activeDeployment(UUID.randomUUID());
    when(h.repository().inRequestOrganization(foreign.credentialId())).thenReturn(false);
    when(h.repository().slotOccupant(2)).thenReturn(Optional.of(foreign));

    assertThatThrownBy(() -> h.controller().deployment(id, new CreateDeployment("model-1", 2)))
        .isInstanceOf(CodedException.class);

    verify(h.repository(), never()).createCandidate(any(), any(), eq(2));
  }

  @Test
  void activeModelEventPayloadUsesSnakeCaseKeys() throws Exception {
    var h = Harness.build();
    UUID id = UUID.randomUUID();
    Deployment deployment = activeDeployment(UUID.randomUUID());
    when(h.repository().deployment(id)).thenReturn(Optional.of(deployment));

    h.controller().activate(id);

    ArgumentCaptor<Object> payload = ArgumentCaptor.forClass(Object.class);
    verify(h.events()).activeModelChanged(any(), payload.capture());
    ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
    Map<String, Object> keys =
        mapper.readValue(mapper.writeValueAsString(payload.getValue()), new TypeReference<>() { });

    assertThat(keys.keySet())
        .containsExactlyInAnyOrder(
            "id",
            "credential_id",
            "provider_key",
            "credential_name",
            "model_id",
            "state",
            "created_at",
            "candidate_slot",
            "chat_verified_at",
            "capabilities")
        .doesNotContain(
            "credentialId", "providerKey", "credentialName", "modelId", "createdAt",
            "candidateSlot", "chatVerifiedAt");
  }

  @Test
  void activateThrowsWhenTheDeploymentGoesMissing() {
    var h = Harness.build();
    UUID id = UUID.randomUUID();
    when(h.repository().deployment(id)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> h.controller().activate(id))
        .isInstanceOf(NoSuchElementException.class);
  }

  @Test
  void archiveCandidateDelegatesToRepository() {
    var h = Harness.build();
    UUID id = UUID.randomUUID();

    h.controller().archiveCandidate(id);

    verify(h.repository()).archiveCandidate(id);
  }

  @Test
  void selectForCalibrationReturnsTheUpdatedDeployment() {
    var h = Harness.build();
    UUID id = UUID.randomUUID();
    Deployment deployment = activeDeployment(UUID.randomUUID());
    when(h.repository().deployment(id)).thenReturn(Optional.of(deployment));

    var result = h.controller().selectForCalibration(id);

    assertThat(result).isEqualTo(expectedDeployment(deployment));
    verify(h.repository()).selectForCalibration(id);
  }

  @Test
  void selectForCalibrationThrowsWhenTheDeploymentGoesMissing() {
    var h = Harness.build();
    UUID id = UUID.randomUUID();
    when(h.repository().deployment(id)).thenReturn(Optional.empty());

    assertThatThrownBy(() -> h.controller().selectForCalibration(id))
        .isInstanceOf(NoSuchElementException.class);
  }

  @Test
  void usageReturnsAggregatedTokens() {
    var h = Harness.build();
    UUID id = UUID.randomUUID();
    when(h.repository().usage(id)).thenReturn(new Usage(11, 22, 33, 44));

    var result = h.controller().usage(id);

    assertThat(result.inputTokens()).isEqualTo(11);
    assertThat(result.evaluations()).isEqualTo(44);
  }
}
