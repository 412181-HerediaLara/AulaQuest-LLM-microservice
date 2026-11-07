package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.GESTOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.PROFESSOR_READ_ONLY_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.TEACHER_ROLE;
import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.DOCENTE_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption.KeyFundsResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.provider.CredentialSummaryResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.provider.DeploymentResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.provider.ModelDescriptorResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.provider.ProviderDescriptorResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.provider.UsageResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.ProviderInvocationGateway;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.ai.ProviderRegistry;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ProviderCredentialRepository;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.AiCredentialFundsService.KeyAccess;
import ar.edu.utn.frc.tup.piv.llm.application.service.AiCredentialFundsService;
import ar.edu.utn.frc.tup.piv.llm.application.service.ProviderCredentialAdminService;
import ar.edu.utn.frc.tup.piv.llm.application.service.ProviderCredentialService;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.DecisionModels;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.EvaluatorSlotRules;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.InferenceSettings;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ModelDescriptor;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import ar.edu.utn.frc.tup.piv.llm.configuration.ProviderRuntimeProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** Provider-neutral administrative API. Its request shape is described by
 * installed adapters. */
@RestController
@RequestMapping("${app.api.private-path}/admin")
public class ProviderCredentialController {

  /** Authorization code of these routes. */
  private static final String AUTHZ_PERMISSION_LLM_CATALOG_READ = "llm.catalog.read";

  /** Authorization rule for the provider and credential reads. */
  private static final String AUTHZ_PERMISSION_LLM_PROVIDER_READ = "llm.provider.read";
  /** Authorization rule for these endpoints. */
  private static final String AUTHZ_PERMISSION_LLM_PROVIDER_WRITE = "llm.provider.write";
  /** Scope de servicio de Back Office para las rutas de credenciales. */
  private static final String BACK_OFFICE_SCOPE = "llm.golden-set.manage";
  /** Authorization rule for the global evaluator-model catalogue (write). */
  private static final String AUTHZ_PERMISSION_LLM_CATALOG_WRITE = "llm.catalog.write";
  /** Mismo texto para el candidato ajeno y el inexistente: no revela cuál es. */
  private static final String MODEL_NOT_FOUND = "El modelo no existe";
  /** Timeout de la prueba de conexión rápida de una credencial/modelo. */
  private static final int TEST_MODEL_TIMEOUT_SECONDS = 30;

  /** Timeout de una conversación de prueba con el modelo. */
  private static final int CHAT_TIMEOUT_SECONDS = 90;

  /** Timeout del emitter SSE del chat en streaming (mayor al de la llamada para
   * dar margen). */
  private static final long STREAM_CHAT_EMITTER_TIMEOUT_MS = 120_000L;

  /** Timeout, en segundos, informado al gateway para la llamada. */
  private static final int STREAM_CHAT_TIMEOUT_LABEL_SECONDS = 120;

  /** Parámetros de ejecución en tiempo de corrida para invocaciones a
   * proveedores LLM. */
  private final ProviderRuntimeProperties properties;

  /** Credenciales y modelos desplegados por proveedor. */
  private final ProviderCredentialRepository repository;

  /** Alta de credenciales: la API key va al Vault. */
  private final ProviderCredentialService credentialService;

  /** Catálogo de adaptadores de proveedor instalados. */
  private final ProviderRegistry registry;

  /** Invoca modelos de proveedor (chat y streaming) para las pruebas de
   * administración. */
  private final ProviderInvocationGateway gateway;

  /** Resuelve la identidad del llamador a partir de las cabeceras. */
  private final GoldenSetAuthorization authorization;

  /** Difunde por SSE los cambios de modelo activo. */
  private final EvaluatorModelEvents events;

  /** Saldo aproximado de cada key. */
  private final AiCredentialFundsService funds;

  /** Aplica presupuesto, circuit breaker y registro de uso a las llamadas de
   * prueba. */
  private final GatewayExecutor executor;

  /** Usos, modelos y baja de proveedores (ADR-027). */
  private final ProviderCredentialAdminService adminService;

  /** Organización del llamador, que no cruza sola al hilo del chat en streaming. */
  private final OrganizationScopeContext organizations;

  /** @param repository credenciales y modelos desplegados por proveedor.
   * @param credentials alta de credenciales con la key en el Vault.
   * @param registry catálogo de adaptadores de proveedor instalados.
   * @param gateway invocación de modelos de proveedor para pruebas
   * @param admin usos, modelos y baja de proveedores (ADR-027) */
  public record ProviderStack(
      ProviderCredentialRepository repository,
      ProviderCredentialService credentials,
      ProviderRegistry registry,
      ProviderInvocationGateway gateway,
      ProviderCredentialAdminService admin) { }

  /** @param providers colaboradores de infraestructura de proveedores.
   * @param propertiesParam parámetros de ejecución en tiempo de corrida.
   * @param authorizationParam resolución de identidad del llamador.
   * @param eventsParam difusión SSE de cambios de modelo activo.
   * @param executorParam ejecutor de gateway
   * @param fundsParam saldo aproximado de cada key */
  public ProviderCredentialController(
      ProviderStack providers,
      ProviderRuntimeProperties propertiesParam,
      GoldenSetAuthorization authorizationParam,
      EvaluatorModelEvents eventsParam,
      GatewayExecutor executorParam,
      AiCredentialFundsService fundsParam) {
    this(providers, propertiesParam, authorizationParam, eventsParam, executorParam, fundsParam,
        new OrganizationScopeContext());
  }

  // El que usa Spring: recibe la organización del llamador en vez de crear una.
  @org.springframework.beans.factory.annotation.Autowired
  ProviderCredentialController(
      ProviderStack providers,
      ProviderRuntimeProperties propertiesParam,
      GoldenSetAuthorization authorizationParam,
      EvaluatorModelEvents eventsParam,
      GatewayExecutor executorParam,
      AiCredentialFundsService fundsParam,
      OrganizationScopeContext organizationsParam) {
    this.organizations = organizationsParam;
    this.repository = providers.repository();
    this.executor = executorParam;
    this.credentialService = providers.credentials();
    this.adminService = providers.admin();
    this.registry = providers.registry();
    this.gateway = providers.gateway();
    this.authorization = authorizationParam;
    this.events = eventsParam;
    this.funds = fundsParam;
    this.properties = propertiesParam;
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
                ModelUnavailableException::new,
                false),
            // La prueba del ADMIN es consumo de plataforma, sin curso.
            new AiCallAttribution(AiCallDomain.PLATFORM, null, null)));
  }

  /** Admin humano con su regla; los servicios conservan la de develop.
   * @return la identidad resuelta del llamador. */
  private CallerIdentity authorize() {
    return authorization.isHumanCaller()
        ? authorization.requirePermittedAccount()
        : authorization.require();
  }

  /** Lista los adaptadores de proveedor instalados.
   * @return página con los proveedores disponibles. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_PROVIDER_READ,
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {AUTHZ_PERMISSION_LLM_PROVIDER_READ, BACK_OFFICE_SCOPE})
  @GetMapping("/providers")
  public ProviderPage providers() {
    authorize();
    return new ProviderPage(
        registry.descriptors().stream().map(ProviderDescriptorResponse::from).toList());
  }

  /** Lista las credenciales de proveedor configuradas.
   * @return página con las credenciales configuradas. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_PROVIDER_READ,
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {AUTHZ_PERMISSION_LLM_PROVIDER_READ, BACK_OFFICE_SCOPE})
  @GetMapping("/provider-credentials")
  public CredentialPage credentials() {
    authorize();
    Map<UUID, KeyFundsResponse> balances = KeyFundsResponse.byKey(funds.balances(KeyAccess.admin(), false));
    return new CredentialPage(repository.list().stream()
        .map(summary -> toSummary(summary, balances.get(summary.id()))).toList());
  }

  /** Crea una nueva credencial de proveedor, validándola contra el adaptador
   * correspondiente y cifrando sus secretos antes de persistirlos.
   * @param request proveedor, nombre visible, configuración y secretos
   * @return la credencial creada (sin exponer los secretos).
   * @throws IllegalArgumentException si los secretos no se pueden */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_PROVIDER_WRITE,
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {AUTHZ_PERMISSION_LLM_PROVIDER_WRITE, BACK_OFFICE_SCOPE})
  @PostMapping("/provider-credentials")
  public CredentialSummaryResponse create(
      @Valid @RequestBody CreateCredential request) {
    var actor = authorize();
    var adapter = registry.required(request.providerKey());
    Map<String, String> configuration =
        request.configuration() == null ? Map.of() : Map.copyOf(request.configuration());
    Map<String, String> secrets =
        request.secrets() == null ? Map.of() : Map.copyOf(request.secrets());
    var material = new ProviderCredentialMaterial(
        adapter.descriptor().key(), configuration, secrets);
    try {
      adapter.validate(material);
    } catch (ProviderException failure) {
      throw ProviderInvocationGateway.redacted(failure, material);
    }
    var saved =
        credentialService.create(
            new ProviderCredentialService.NewCredentialCommand(
                request.providerKey(),
                request.displayName(),
                request.configuration() == null ? Map.of() : request.configuration(),
                request.secrets() == null ? Map.of() : request.secrets(),
                null),
            actor.delegatedUserId());
    return new CredentialSummaryResponse(
        saved.id(),
        saved.providerKey(),
        saved.displayName(),
        saved.configuration(),
        saved.mask(),
        saved.state(),
        saved.createdAt(),
        null,
        List.of(),
        List.of(),
        null);
  }

  /** Quita un proveedor que ninguna función usa (409 si alguna lo usa): borra
   * su key del Vault, archiva sus modelos y lo deshabilita (ADR-027).
   * @param id proveedor a quitar.
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_PROVIDER_WRITE,
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {AUTHZ_PERMISSION_LLM_PROVIDER_WRITE, BACK_OFFICE_SCOPE})
  @DeleteMapping("/provider-credentials/{id}")
  public void disable(@PathVariable UUID id) {
    authorize();
    adminService.remove(null, id);
  }

  /** Consulta al proveedor qué modelos están disponibles con la credencial.
   * @param id credencial activa a usar.
   * @return los modelos descubiertos que el servidor permite registrar.
   * @throws IllegalStateException si la credencial no está activa. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_PROVIDER_WRITE,
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {AUTHZ_PERMISSION_LLM_PROVIDER_WRITE, BACK_OFFICE_SCOPE})
  @PostMapping("/provider-credentials/{id}/discover-models")
  public ModelPage discover(@PathVariable UUID id) {
    authorize();
    var credential = ownCredential(id);
    var material = gateway.material(credential);
    try {
      return new ModelPage(
          registry.required(credential.providerKey()).discoverModels(material).stream()
              // La misma lista que "Probar conexión": lo que no se puede
              // registrar no se ofrece.
              .filter(m -> adminService.discoverable(m.modelId()))
              .map(ModelDescriptorResponse::from)
              .toList());
    } catch (RuntimeException failure) {
      throw ProviderInvocationGateway.redacted(failure, material);
    }
  }

  /** Prueba la conexión con un modelo candidato enviándole un mensaje fijo.
   * @param id credencial activa a usar.
   * @param request modelo a probar.
   * @return la respuesta del modelo a la prueba.
   * @throws IllegalStateException si la credencial no está activa */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_PROVIDER_WRITE,
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {AUTHZ_PERMISSION_LLM_PROVIDER_WRITE, BACK_OFFICE_SCOPE})
  @PostMapping("/provider-credentials/{id}/test-model")
  public ChatResponse testModel(
      @PathVariable UUID id,
      @Valid @RequestBody CreateDeployment request) {
    var actor = authorize();
    var credential = ownCredential(id);
    if (DecisionModels.isDecision(request.modelId())) {
      throw new CodedException(
          CatalogCodes.LLM_DEPLOYMENT_KIND_MISMATCH,
          "Jev es un modelo de decisiones y no responde chat: probalo con «Probar conexión» o asignándolo al clasificador",
          Map.of("modelId", request.modelId().trim(), "expectedKind", "chat"));
    }
    String prueba = "Respondé únicamente: conexión operativa.";
    var material = gateway.material(credential);
    ProviderReply reply;
    try {
      reply = viaGateway(
          credential.providerKey(),
          request.modelId().trim(),
          prueba,
          TEST_MODEL_TIMEOUT_SECONDS,
          () -> gateway.administrativeProbe(credential,
              new ProviderInvocation(request.modelId().trim(), prueba,
                  defaults(), Duration.ofSeconds(TEST_MODEL_TIMEOUT_SECONDS)), actor));
    } catch (RuntimeException failure) {
      throw ProviderInvocationGateway.redacted(failure, material);
    }
    return new ChatResponse(reply.text(), reply.inputTokens(), reply.outputTokens());
  }

  /** Registra un modelo candidato (deployment) para la credencial, en el slot.
   * @param id credencial activa a usar.
   * @param request modelo y slot del candidato.
   * @return el candidato registrado.
   * @throws IllegalStateException si la credencial no está activa. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_PROVIDER_WRITE,
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {AUTHZ_PERMISSION_LLM_PROVIDER_WRITE, BACK_OFFICE_SCOPE})
  @PostMapping("/provider-credentials/{id}/deployments")
  public DeploymentResponse deployment(
      @PathVariable UUID id,
      @Valid @RequestBody CreateDeployment request) {
    authorize();
    var credential = ownCredential(id);
    requireNotHeldElsewhere(repository.slotOccupant(request.slot()).stream());
    var adapter = registry.required(credential.providerKey());
    var model =
        new ModelDescriptor(
            request.modelId().trim(),
            request.modelId().trim(),
            null,
            adapter.descriptor().capabilities(),
            Map.of());
    return toDeployment(repository.createCandidate(id, model, request.slot()));
  }

  /** Lista todos los modelos candidatos (deployments) registrados.
   * @return página con los modelos candidatos. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_CATALOG_READ,
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {BACK_OFFICE_SCOPE})
  @GetMapping("/evaluator-models")
  public DeploymentPage deployments() {
    authorize();
    return new DeploymentPage(
        repository.deployments().stream().map(ProviderCredentialController::toDeployment).toList());
  }

  /** Obtiene el modelo actualmente activo como evaluador. Es uno solo para toda
   * la plataforma hasta el PR 3 del aislamiento, así que si es de otra organización
   * responde como si no hubiera ninguno: mostrarlo revelaría el nombre de su key.
   * @return 200 con el modelo activo, o con cuerpo nulo si no hay ninguno. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_CATALOG_READ,
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {BACK_OFFICE_SCOPE})
  @GetMapping("/evaluator-models/active")
  public ResponseEntity<DeploymentResponse> active() {
    authorize();
    return ResponseEntity.ok(repository.active().filter(this::ofRequestOrganization)
        .map(ProviderCredentialController::toDeployment).orElse(null));
  }

  /** Obtiene el modelo actualmente seleccionado como objetivo de calibración.
   * Los docentes pueden leerlo para calcular y ejecutar la calibración de su
   * curso; la administración del modelo conserva la autorización de ADMIN.
   * The calibration pages read it, so it is gated by the calibration read code
   * those packs hold instead of the provider catalog codes.
   * @return 200 con el modelo objetivo, o con cuerpo nulo si no hay ninguno. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.calibrations.read",
      legacyRoles = {ADMIN_ROLE, GESTOR_ROLE, PROFESSOR_ROLE, PROFESSOR_READ_ONLY_ROLE, TEACHER_ROLE, DOCENTE_ROLE},
      serviceScopes = {BACK_OFFICE_SCOPE})
  @GetMapping("/evaluator-models/calibration-target")
  public ResponseEntity<DeploymentResponse> calibrationTarget() {
    authorization.requirePermittedUserOrService();
    // Como el activo: si es de otra organización, no se muestra.
    return ResponseEntity.ok(repository.calibrationTarget().filter(this::ofRequestOrganization)
        .map(ProviderCredentialController::toDeployment).orElse(null));
  }

  /** Se suscribe a los eventos de cambio de modelo activo, vía Server-Sent
   * Events. Solo recibe los que activa su propia organización.
   * @return el emitter suscrito. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_CATALOG_READ,
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {BACK_OFFICE_SCOPE})
  @GetMapping(value = "/evaluator-models/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
  public SseEmitter subscribeToEvents() {
    authorize();
    return events.subscribe(organizations.organizationId().orElse(null));
  }

  /** Envía un mensaje de prueba a un modelo candidato y registra el consumo.
   * @param id modelo candidato a usar.
   * @param request mensaje a enviar.
   * @return la respuesta del modelo.
   * @throws ResourceNotFoundException si el modelo no existe. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_CATALOG_WRITE,
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {BACK_OFFICE_SCOPE})
  @PostMapping("/evaluator-models/{id}/chat")
  public ChatResponse chat(
      @PathVariable UUID id,
      @Valid @RequestBody ChatRequest request) {
    authorize();
    requireOwnDeployment(id);
    var deployment =
        repository
            .deployment(id)
            .orElseThrow(() -> new ResourceNotFoundException(MODEL_NOT_FOUND));
    var reply =
        viaGateway(
            deployment.providerKey(),
            deployment.modelId(),
            request.message().trim(),
            CHAT_TIMEOUT_SECONDS,
            () ->
                gateway.invoke(id, credential(deployment.credentialId()),
                    new ProviderInvocation(
                        deployment.modelId(), request.message().trim(), defaults(),
                        Duration.ofSeconds(CHAT_TIMEOUT_SECONDS))));
    repository.recordUsage(id, "ADMIN_TEST", reply.inputTokens(), reply.outputTokens());
    return new ChatResponse(reply.text(), reply.inputTokens(), reply.outputTokens());
  }

  /** Envía un mensaje de prueba a un modelo candidato y transmite la respuesta.
   * @param id modelo candidato a usar.
   * @param request mensaje a enviar.
   * @return el emitter con los eventos de la respuesta en streaming.
   * @throws ResourceNotFoundException si el modelo no existe. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_CATALOG_WRITE,
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {BACK_OFFICE_SCOPE})
  @PostMapping(
      value = "/evaluator-models/{id}/chat/stream",
      produces = MediaType.TEXT_EVENT_STREAM_VALUE)
  public SseEmitter streamChat(
      @PathVariable UUID id,
      @Valid @RequestBody ChatRequest request) {
    authorize();
    requireOwnDeployment(id);
    var deployment =
        repository
            .deployment(id)
            .orElseThrow(() -> new ResourceNotFoundException(MODEL_NOT_FOUND));
    var emitter = new SseEmitter(STREAM_CHAT_EMITTER_TIMEOUT_MS);
    var contextual = AiCallScope.propagate(
        () -> {
          streamChat(id, deployment, request, emitter);
          return null;
        });
    UUID organization = organizations.organizationId().orElse(null);
    Thread.ofVirtual().start(() -> {
      try (var ignored = organization == null ? null : organizations.bindOrganization(organization)) {
        contextual.get();
      }
    });
    return emitter;
  }

  private void streamChat(UUID id, ProviderCredentialRepository.Deployment deployment,
      ChatRequest request, SseEmitter emitter) {
    try {
      var reply = viaGateway(deployment.providerKey(), deployment.modelId(), request.message().trim(),
          STREAM_CHAT_TIMEOUT_LABEL_SECONDS, () -> gateway.stream(id, credential(deployment.credentialId()),
              new ProviderInvocationGateway.StreamInvocation(deployment.modelId(), request.message().trim(),
                  defaults(), Duration.ofSeconds(CHAT_TIMEOUT_SECONDS)), delta -> send(emitter, "delta", delta)));
      repository.recordUsage(id, "ADMIN_TEST", reply.inputTokens(), reply.outputTokens());
      repository.markChatVerified(id);
      emitter.send(SseEmitter.event().name("done").data(""));
      emitter.complete();
    } catch (Exception exception) {
      send(emitter, "error", "No se pudo completar la respuesta del proveedor.");
      emitter.complete();
    }
  }

  /** Activa un modelo candidato como el evaluador vigente y notifica el cambio
   * por SSE.
   * @param id modelo candidato a activar.
   * @return el modelo activado. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_CATALOG_WRITE,
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {BACK_OFFICE_SCOPE})
  @PostMapping("/evaluator-models/{id}/activate")
  public DeploymentResponse activate(
      @PathVariable UUID id) {
    authorize();
    requireOwnDeployment(id);
    requireNotHeldElsewhere(repository.evaluatorInUse().stream());
    repository.activate(id);
    var active = repository.deployment(id).orElseThrow();
    DeploymentResponse response = toDeployment(active);
    events.activeModelChanged(organizations.organizationId().orElse(null), response);
    return response;
  }

  /** Archiva un modelo candidato, liberando su slot.
   * @param id modelo candidato a archivar.
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_CATALOG_WRITE,
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {BACK_OFFICE_SCOPE})
  @DeleteMapping("/evaluator-models/{id}")
  public void archiveCandidate(@PathVariable UUID id) {
    authorize();
    requireOwnDeployment(id);
    repository.archiveCandidate(id);
  }

  /** Selecciona un modelo candidato como objetivo de la próxima calibración.
   * @param id modelo candidato a seleccionar.
   * @return el modelo seleccionado. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_CATALOG_WRITE,
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {BACK_OFFICE_SCOPE})
  @PostMapping("/evaluator-models/{id}/select-for-calibration")
  public DeploymentResponse selectForCalibration(
      @PathVariable UUID id) {
    authorize();
    requireOwnDeployment(id);
    // Lo mismo que activate: la calibración aprobada promueve este objetivo.
    requireNotHeldElsewhere(repository.evaluatorInUse().stream());
    repository.selectForCalibration(id);
    return toDeployment(repository.deployment(id).orElseThrow());
  }

  /** Consulta el consumo de tokens acumulado de un modelo candidato.
   * @param id modelo candidato a consultar.
   * @return el consumo acumulado del modelo. */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_CATALOG_READ,
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {BACK_OFFICE_SCOPE})
  @GetMapping("/evaluator-models/{id}/usage")
  public UsageResponse usage(
      @PathVariable UUID id) {
    authorize();
    requireOwnDeployment(id);
    return toUsage(repository.usage(id));
  }

  private CredentialSummaryResponse toSummary(ProviderCredentialRepository.CredentialSummary summary,
      KeyFundsResponse keyFunds) {
    return new CredentialSummaryResponse(
        summary.id(),
        summary.providerKey(),
        summary.displayName(),
        summary.configuration(),
        summary.mask(),
        summary.state(),
        summary.createdAt(),
        summary.rotatedAt(),
        adminService.models(summary.id()).stream()
            .map(m -> new CredentialSummaryResponse.Model(m.id(), m.modelId(), m.kind())).toList(),
        adminService.usages(summary.id()).stream()
            .map(u -> new CredentialSummaryResponse.Usage(
                u.function(), u.role(), u.deploymentId(), u.modelId(), u.courseCohortId()))
            .toList(),
        keyFunds);
  }

  private static DeploymentResponse toDeployment(
      ProviderCredentialRepository.Deployment deployment) {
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

  private static UsageResponse toUsage(ProviderCredentialRepository.Usage usage) {
    return new UsageResponse(
        usage.inputTokens(), usage.outputTokens(), usage.adminTests(), usage.evaluations());
  }

  // Rutas por id de candidato: cada organización tiene su ADMIN, y sin
  // esto uno podría usar o archivar el modelo de otra. Lo ajeno responde
  // igual que lo inexistente. runtimeDeployment incluye los archivados:
  // uno propio conserva la respuesta que cada ruta le da hoy.
  private void requireOwnDeployment(UUID id) {
    repository.runtimeDeployment(id)
        .filter(this::ofRequestOrganization)
        .orElseThrow(() -> new ResourceNotFoundException(MODEL_NOT_FOUND));
  }

  // Hasta el PR 3 hay un solo evaluador, un solo objetivo y tres slots para
  // todas las organizaciones. Ninguna pisa lo que otra tiene en uso: 409 en
  // vez de archivarlo o reemplazarlo. Revela que otra lo usa, no qué modelo.
  // Se mira antes del UPDATE, sin bloqueo: dos ADMIN a la vez podrían
  // cruzarse. Alcanza como freno temporal hasta el PR 3.
  private void requireNotHeldElsewhere(Stream<ProviderCredentialRepository.Deployment> held) {
    if (held.anyMatch(deployment -> !ofRequestOrganization(deployment))) {
      throw new CodedException(LlmErrorCode.CONFLICT.code(),
          "Otra organización usa este evaluador, objetivo o tarjeta");
    }
  }

  private boolean ofRequestOrganization(ProviderCredentialRepository.Deployment deployment) {
    return repository.inRequestOrganization(deployment.credentialId());
  }

  // Las rutas por id de key del administrador de una organización: la de otra
  // responde igual que una que no existe.
  private ProviderCredentialPort.Credential ownCredential(UUID id) {
    if (!repository.inRequestOrganization(id)) {
      throw new ResourceNotFoundException("El proveedor no existe");
    }
    return credential(id);
  }

  private ProviderCredentialPort.Credential credential(UUID id) {
    return repository
        .get(id)
        .filter(value -> "ACTIVE".equals(value.state()))
        .orElseThrow(() -> LlmErrorCode.LLM_CREDENTIAL_NOT_ACTIVE.exception(
            "La credencial no está activa", Map.of("credentialId", id)));
  }

  private InferenceSettings defaults() {
    return new InferenceSettings(
        "admin-v2", null, null, null, null, false, properties.defaultMaxOutputTokens());
  }

  private void send(SseEmitter emitter, String event, String data) {
    try {
      emitter.send(SseEmitter.event().name(event).data(data));
    } catch (IOException exception) {
      throw new IllegalStateException("El cliente cerró el chat", exception);
    }
  }

  public record CreateCredential(
      @NotBlank @JsonProperty("provider_key") String providerKey,
      @NotBlank @JsonProperty("display_name") String displayName,
      Map<String, String> configuration,
      Map<String, String> secrets) { }

  public record CreateDeployment(
      @NotBlank @JsonProperty("model_id") String modelId,
      @jakarta.validation.constraints.Min(EvaluatorSlotRules.MIN_CANDIDATE_SLOT)
          @jakarta.validation.constraints.Max(EvaluatorSlotRules.MAX_CANDIDATE_SLOT)
          Integer slot) {
    /** Construye la solicitud usando el slot 1 por defecto.
     * @param modelIdParam id del modelo a registrar. */
    public CreateDeployment(String modelIdParam) {
      this(modelIdParam, 1);
    }
  }

  public record ChatRequest(@NotBlank String message) { }

  public record ChatResponse(
      String text,
      @JsonProperty("input_tokens") int inputTokens,
      @JsonProperty("output_tokens") int outputTokens) { }

  public record ProviderPage(List<ProviderDescriptorResponse> items) { }

  public record CredentialPage(List<CredentialSummaryResponse> items) { }

  public record ModelPage(List<ModelDescriptorResponse> items) { }

  public record DeploymentPage(List<DeploymentResponse> items) { }
}
