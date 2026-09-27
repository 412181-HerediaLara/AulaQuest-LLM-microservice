package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.EncryptedSecretService;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.ProviderInvocationGateway;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.ProviderRegistry;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ModelDescriptor;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.util.MultiValueMap;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** Provider-neutral administrative API. Its request shape is described by
 * installed adapters. */
@RestController
@RequestMapping("${app.api.private-path}/admin")
public class ProviderCredentialController {
  /** Timeout de la prueba de conexión rápida de una credencial/modelo. */
  private static final int TEST_MODEL_TIMEOUT_SECONDS = 30;

  /** Timeout de una conversación de prueba con el modelo. */
  private static final int CHAT_TIMEOUT_SECONDS = 90;

  /** Timeout del emitter SSE del chat en streaming (mayor al de la llamada para
   * dar margen). */
  private static final long STREAM_CHAT_EMITTER_TIMEOUT_MS = 120_000L;

  /** Timeout, en segundos, informado al gateway para la llamada. */
  private static final int STREAM_CHAT_TIMEOUT_LABEL_SECONDS = 120;

  /** Cantidad máxima de modelos candidatos que puede tener un proveedor a la
   * vez. */
  private static final int MAX_DEPLOYMENT_SLOT = 3;

  /** Tokens de salida máximos por defecto en las pruebas de administración. */
  private static final int DEFAULT_MAX_OUTPUT_TOKENS = 512;

  /** Credenciales y modelos desplegados por proveedor. */
  private final ProviderCredentialRepository repository;

  /** Cifra los secretos de las credenciales antes de persistirlos. */
  private final EncryptedSecretService crypto;

  /** Catálogo de adaptadores de proveedor instalados. */
  private final ProviderRegistry registry;

  /** Invoca modelos de proveedor (chat y streaming) para las pruebas de
   * administración. */
  private final ProviderInvocationGateway gateway;

  /** Resuelve la identidad del llamador a partir de las cabeceras. */
  private final GoldenSetAuthorization authorization;

  /** Difunde por SSE los cambios de modelo activo. */
  private final EvaluatorModelEvents events;

  /** Serializa los secretos de credenciales antes de cifrarlos. */
  private final ObjectMapper json;

  /** Aplica presupuesto, circuit breaker y registro de uso a las llamadas de
   * prueba. */
  private final GatewayExecutor executor;

  /** Colaboradores de infraestructura de proveedores, agrupados para no inflar
   * el constructor.
   * @param repository credenciales y modelos desplegados por proveedor.
   * @param crypto cifrado de secretos de credenciales.
   * @param registry catálogo de adaptadores de proveedor instalados.
   * @param gateway invocación de modelos de proveedor para pruebas */
  public record ProviderStack(
      ProviderCredentialRepository repository,
      EncryptedSecretService crypto,
      ProviderRegistry registry,
      ProviderInvocationGateway gateway) { }

  /** @param providers colaboradores de infraestructura de proveedores.
   * @param authorizationParam resolución de identidad del llamador.
   * @param eventsParam difusión SSE de cambios de modelo activo.
   * @param jsonParam serializador usado para cifrar secretos.
   * @param executorParam ejecutor de gateway */
  @org.springframework.beans.factory.annotation.Autowired
  public ProviderCredentialController(
      ProviderStack providers,
      GoldenSetAuthorization authorizationParam,
      EvaluatorModelEvents eventsParam,
      ObjectMapper jsonParam,
      GatewayExecutor executorParam) {
    this.repository = providers.repository();
    this.executor = executorParam;
    this.crypto = providers.crypto();
    this.registry = providers.registry();
    this.gateway = providers.gateway();
    this.authorization = authorizationParam;
    this.events = eventsParam;
    this.json = jsonParam;
  }

  /** Compatibilidad: sin gateway efectivo (presupuesto, breaker y registro de
   * uso desactivados).
   * @param providers colaboradores de infraestructura de proveedores.
   * @param authorizationParam resolución de identidad del llamador.
   * @param eventsParam difusión SSE de cambios de modelo activo.
   * @param jsonParam serializador usado para cifrar secretos. */
  public ProviderCredentialController(
      ProviderStack providers,
      GoldenSetAuthorization authorizationParam,
      EvaluatorModelEvents eventsParam,
      ObjectMapper jsonParam) {
    this(providers, authorizationParam, eventsParam, jsonParam, GatewayExecutor.disabled());
  }

  /** @param providerKey clave del proveedor a probar.
   * @param model modelo a probar.
   * @param message mensaje de prueba enviado al modelo.
   * @param timeoutSeconds timeout de la llamada.
   * @param call invocación real al proveedor.
   * @return la respuesta del proveedor. */
  private ProviderReply viaGateway(
      String providerKey,
      String model,
      String message,
      int timeoutSeconds,
      Supplier<ProviderReply> call) {
    return executor.run(
        new GatewayExecutor.Spec<>(
            new GatewayExecutor.Target(ModelFunction.EVALUATOR, providerKey, model),
            new GatewayExecutor.Execution<>(
                GatewayUsageLog.estimateTokens(message),
                Duration.ofSeconds(timeoutSeconds),
                new GatewayExecutor.Callbacks<>(
                    call,
                    reply -> new int[] {reply.inputTokens(), reply.outputTokens()},
                    reply -> { })),
            new GatewayExecutor.FailurePolicy(
                "El proveedor no respondió a tiempo",
                "El proveedor no pudo responder la prueba",
                IllegalStateException::new,
                false)));
  }

  /** Lista los adaptadores de proveedor instalados.
   * @param headers cabeceras HTTP con la identidad del llamador.
   * @return página con los proveedores disponibles. */
  @GetMapping("/providers")
  public ProviderPage providers(@RequestHeader MultiValueMap<String, String> headers) {
    authorization.require(headers);
    return new ProviderPage(registry.descriptors());
  }

  /** Lista las credenciales de proveedor configuradas.
   * @param headers cabeceras HTTP con la identidad del llamador.
   * @return página con las credenciales configuradas. */
  @GetMapping("/provider-credentials")
  public CredentialPage credentials(@RequestHeader MultiValueMap<String, String> headers) {
    authorization.require(headers);
    return new CredentialPage(repository.list());
  }

  /** Crea una nueva credencial de proveedor, validándola contra el adaptador
   * correspondiente y cifrando sus secretos antes de persistirlos.
   * @param request proveedor, nombre visible, configuración y secretos
   * @param headers cabeceras HTTP con la identidad del llamador.
   * @return la credencial creada (sin exponer los secretos).
   * @throws IllegalArgumentException si los secretos no se pueden */
  @PostMapping("/provider-credentials")
  public ProviderCredentialRepository.CredentialSummary create(
      @Valid @RequestBody CreateCredential request, @RequestHeader MultiValueMap<String, String> headers) {
    var actor = authorization.require(headers);
    var adapter = registry.required(request.providerKey());
    Map<String, String> configuration =
        request.configuration() == null ? Map.of() : Map.copyOf(request.configuration());
    Map<String, String> secrets =
        request.secrets() == null ? Map.of() : Map.copyOf(request.secrets());
    var material =
        new ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial(
            adapter.descriptor().key(), configuration, secrets);
    adapter.validate(material);
    String encrypted;
    try {
      encrypted = json.writeValueAsString(secrets);
    } catch (Exception exception) {
      throw new IllegalArgumentException("secrets inválidos", exception);
    }
    var saved =
        repository.create(
            new ProviderCredentialRepository.NewCredential(
                adapter.descriptor().key(),
                request.displayName().trim(),
                configuration,
                crypto.encrypt(encrypted),
                "•••• configurada"),
            actor.delegatedUserId());
    return new ProviderCredentialRepository.CredentialSummary(
        new ProviderCredentialRepository.CredentialIdentity(saved.id(), saved.providerKey(), saved.displayName()),
        new ProviderCredentialRepository.CredentialSummaryDetails(
            saved.configuration(), saved.mask(), saved.state(), saved.createdAt()));
  }

  /** Deshabilita una credencial de proveedor.
   * @param id credencial a deshabilitar.
   * @param headers cabeceras HTTP con la identidad del llamador. */
  @DeleteMapping("/provider-credentials/{id}")
  public void disable(@PathVariable UUID id, @RequestHeader MultiValueMap<String, String> headers) {
    authorization.require(headers);
    repository.disable(id);
  }

  /** Consulta al proveedor qué modelos están disponibles con la credencial.
   * @param id credencial activa a usar.
   * @param headers cabeceras HTTP con la identidad del llamador.
   * @return los modelos descubiertos.
   * @throws IllegalStateException si la credencial no está activa. */
  @PostMapping("/provider-credentials/{id}/discover-models")
  public ModelPage discover(@PathVariable UUID id, @RequestHeader MultiValueMap<String, String> headers) {
    authorization.require(headers);
    var credential = credential(id);
    return new ModelPage(
        registry.required(credential.providerKey()).discoverModels(gateway.material(credential)));
  }

  /** Prueba la conexión con un modelo candidato enviándole un mensaje fijo.
   * @param id credencial activa a usar.
   * @param request modelo a probar.
   * @param headers cabeceras HTTP con la identidad del llamador.
   * @return la respuesta del modelo a la prueba.
   * @throws IllegalStateException si la credencial no está activa */
  @PostMapping("/provider-credentials/{id}/test-model")
  public ChatResponse testModel(
      @PathVariable UUID id,
      @Valid @RequestBody CreateDeployment request,
      @RequestHeader MultiValueMap<String, String> headers) {
    authorization.require(headers);
    var credential = credential(id);
    String prueba = "Respondé únicamente: conexión operativa.";
    var reply =
        viaGateway(
            credential.providerKey(),
            request.modelId().trim(),
            prueba,
            TEST_MODEL_TIMEOUT_SECONDS,
            () ->
                gateway.invoke(
                    credential,
                    request.modelId().trim(),
                    prueba,
                    defaults(),
                    Duration.ofSeconds(TEST_MODEL_TIMEOUT_SECONDS)));
    return new ChatResponse(reply.text(), reply.inputTokens(), reply.outputTokens());
  }

  /** Registra un modelo candidato (deployment) para la credencial, en el slot.
   * @param id credencial activa a usar.
   * @param request modelo y slot del candidato.
   * @param headers cabeceras HTTP con la identidad del llamador.
   * @return el candidato registrado.
   * @throws IllegalStateException si la credencial no está activa. */
  @PostMapping("/provider-credentials/{id}/deployments")
  public ProviderCredentialRepository.Deployment deployment(
      @PathVariable UUID id,
      @Valid @RequestBody CreateDeployment request,
      @RequestHeader MultiValueMap<String, String> headers) {
    authorization.require(headers);
    var credential = credential(id);
    var adapter = registry.required(credential.providerKey());
    var model =
        new ModelDescriptor(
            request.modelId().trim(),
            request.modelId().trim(),
            null,
            adapter.descriptor().capabilities(),
            Map.of());
    return repository.createCandidate(id, model, request.slot());
  }

  /** Lista todos los modelos candidatos (deployments) registrados.
   * @param headers cabeceras HTTP con la identidad del llamador.
   * @return página con los modelos candidatos. */
  @GetMapping("/evaluator-models")
  public DeploymentPage deployments(@RequestHeader MultiValueMap<String, String> headers) {
    authorization.require(headers);
    return new DeploymentPage(repository.deployments());
  }

  /** Obtiene el modelo actualmente activo como evaluador.
   * @param headers cabeceras HTTP con la identidad del llamador.
   * @return 200 con el modelo activo, o con cuerpo nulo si no hay ninguno. */
  @GetMapping("/evaluator-models/active")
  public ResponseEntity<ProviderCredentialRepository.Deployment> active(
      @RequestHeader MultiValueMap<String, String> headers) {
    authorization.require(headers);
    return ResponseEntity.ok(repository.active().orElse(null));
  }

  /** Obtiene el modelo actualmente seleccionado como objetivo de calibración.
   * @param headers cabeceras HTTP con la identidad del llamador.
   * @return 200 con el modelo objetivo, o con cuerpo nulo si no hay ninguno. */
  @GetMapping("/evaluator-models/calibration-target")
  public ResponseEntity<ProviderCredentialRepository.Deployment> calibrationTarget(
      @RequestHeader MultiValueMap<String, String> headers) {
    authorization.require(headers);
    return ResponseEntity.ok(repository.calibrationTarget().orElse(null));
  }

  /** Se suscribe a los eventos de cambio de modelo activo, vía Server-Sent
   * Events.
   * @param headers cabeceras HTTP con la identidad del llamador.
   * @return el emitter suscrito. */
  @GetMapping(value = "/evaluator-models/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
  public SseEmitter subscribeToEvents(@RequestHeader MultiValueMap<String, String> headers) {
    authorization.require(headers);
    return events.subscribe();
  }

  /** Envía un mensaje de prueba a un modelo candidato y registra el consumo.
   * @param id modelo candidato a usar.
   * @param request mensaje a enviar.
   * @param headers cabeceras HTTP con la identidad del llamador.
   * @return la respuesta del modelo.
   * @throws ResourceNotFoundException si el modelo no existe. */
  @PostMapping("/evaluator-models/{id}/chat")
  public ChatResponse chat(
      @PathVariable UUID id,
      @Valid @RequestBody ChatRequest request,
      @RequestHeader MultiValueMap<String, String> headers) {
    authorization.require(headers);
    var deployment =
        repository
            .deployment(id)
            .orElseThrow(() -> new ResourceNotFoundException("El modelo no existe"));
    var reply =
        viaGateway(
            deployment.providerKey(),
            deployment.modelId(),
            request.message().trim(),
            CHAT_TIMEOUT_SECONDS,
            () ->
                gateway.invoke(
                    credential(deployment.credentialId()),
                    deployment.modelId(),
                    request.message().trim(),
                    defaults(),
                    Duration.ofSeconds(CHAT_TIMEOUT_SECONDS)));
    repository.recordUsage(id, "ADMIN_TEST", reply.inputTokens(), reply.outputTokens());
    return new ChatResponse(reply.text(), reply.inputTokens(), reply.outputTokens());
  }

  /** Envía un mensaje de prueba a un modelo candidato y transmite la respuesta.
   * @param id modelo candidato a usar.
   * @param request mensaje a enviar.
   * @param headers cabeceras HTTP con la identidad del llamador.
   * @return el emitter con los eventos de la respuesta en streaming.
   * @throws ResourceNotFoundException si el modelo no existe. */
  @PostMapping(
      value = "/evaluator-models/{id}/chat/stream",
      produces = MediaType.TEXT_EVENT_STREAM_VALUE)
  public SseEmitter streamChat(
      @PathVariable UUID id,
      @Valid @RequestBody ChatRequest request,
      @RequestHeader MultiValueMap<String, String> headers) {
    authorization.require(headers);
    var deployment =
        repository
            .deployment(id)
            .orElseThrow(() -> new ResourceNotFoundException("El modelo no existe"));
    var emitter = new SseEmitter(STREAM_CHAT_EMITTER_TIMEOUT_MS);
    Thread.ofVirtual()
        .start(
            () -> {
              try {
                var reply =
                    viaGateway(
                        deployment.providerKey(),
                        deployment.modelId(),
                        request.message().trim(),
                        STREAM_CHAT_TIMEOUT_LABEL_SECONDS,
                        () ->
                            gateway.stream(
                                credential(deployment.credentialId()),
                                new ProviderInvocationGateway.StreamInvocation(
                                    deployment.modelId(),
                                    request.message().trim(),
                                    defaults(),
                                    Duration.ofSeconds(CHAT_TIMEOUT_SECONDS)),
                                delta -> send(emitter, "delta", delta)));
                repository.recordUsage(id, "ADMIN_TEST", reply.inputTokens(), reply.outputTokens());
                repository.markChatVerified(id);
                emitter.send(SseEmitter.event().name("done").data(""));
                emitter.complete();
              } catch (Exception exception) {
                send(emitter, "error", "No se pudo completar la respuesta del proveedor.");
                emitter.complete();
              }
            });
    return emitter;
  }

  /** Activa un modelo candidato como el evaluador vigente y notifica el cambio
   * por SSE.
   * @param id modelo candidato a activar.
   * @param headers cabeceras HTTP con la identidad del llamador.
   * @return el modelo activado. */
  @PostMapping("/evaluator-models/{id}/activate")
  public ProviderCredentialRepository.Deployment activate(
      @PathVariable UUID id, @RequestHeader MultiValueMap<String, String> headers) {
    authorization.require(headers);
    repository.activate(id);
    var active = repository.deployment(id).orElseThrow();
    events.activeModelChanged(active);
    return active;
  }

  /** Archiva un modelo candidato, liberando su slot.
   * @param id modelo candidato a archivar.
   * @param headers cabeceras HTTP con la identidad del llamador. */
  @DeleteMapping("/evaluator-models/{id}")
  public void archiveCandidate(@PathVariable UUID id, @RequestHeader MultiValueMap<String, String> headers) {
    authorization.require(headers);
    repository.archiveCandidate(id);
  }

  /** Selecciona un modelo candidato como objetivo de la próxima calibración.
   * @param id modelo candidato a seleccionar.
   * @param headers cabeceras HTTP con la identidad del llamador.
   * @return el modelo seleccionado. */
  @PostMapping("/evaluator-models/{id}/select-for-calibration")
  public ProviderCredentialRepository.Deployment selectForCalibration(
      @PathVariable UUID id, @RequestHeader MultiValueMap<String, String> headers) {
    authorization.require(headers);
    repository.selectForCalibration(id);
    return repository.deployment(id).orElseThrow();
  }

  /** Consulta el consumo de tokens acumulado de un modelo candidato.
   * @param id modelo candidato a consultar.
   * @param headers cabeceras HTTP con la identidad del llamador.
   * @return el consumo acumulado del modelo. */
  @GetMapping("/evaluator-models/{id}/usage")
  public ProviderCredentialRepository.Usage usage(
      @PathVariable UUID id, @RequestHeader MultiValueMap<String, String> headers) {
    authorization.require(headers);
    return repository.usage(id);
  }

  private ProviderCredentialRepository.Credential credential(UUID id) {
    return repository
        .get(id)
        .filter(value -> "ACTIVE".equals(value.state()))
        .orElseThrow(() -> new IllegalStateException("La credencial no está activa"));
  }

  private InferenceSettings defaults() {
    return new InferenceSettings(
        "admin-v2", null, null, null, null, false, DEFAULT_MAX_OUTPUT_TOKENS);
  }

  private void send(SseEmitter emitter, String event, String data) {
    try {
      emitter.send(SseEmitter.event().name(event).data(data));
    } catch (java.io.IOException exception) {
      throw new IllegalStateException("El cliente cerró el chat", exception);
    }
  }

  public record CreateCredential(
      @NotBlank String providerKey,
      @NotBlank String displayName,
      Map<String, String> configuration,
      Map<String, String> secrets) { }

  public record CreateDeployment(
      @NotBlank String modelId,
      @jakarta.validation.constraints.Min(1)
          @jakarta.validation.constraints.Max(MAX_DEPLOYMENT_SLOT)
          Integer slot) {
    /** Construye la solicitud usando el slot 1 por defecto.
     * @param modelIdParam id del modelo a registrar. */
    public CreateDeployment(String modelIdParam) {
      this(modelIdParam, 1);
    }
  }

  public record ChatRequest(@NotBlank String message) { }

  public record ChatResponse(String text, int inputTokens, int outputTokens) { }

  public record ProviderPage(
      List<ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderDescriptor> items) { }

  public record CredentialPage(List<ProviderCredentialRepository.CredentialSummary> items) { }

  public record ModelPage(List<ModelDescriptor> items) { }

  public record DeploymentPage(List<ProviderCredentialRepository.Deployment> items) { }
}
