package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.provider.CredentialSummaryResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.service.DeploymentCapabilityLimitsService;
import ar.edu.utn.frc.tup.piv.llm.application.service.ProviderCredentialAdminService;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Proveedores LLM del Backoffice (ADR-027): editar, probar y rotar la key,
 * modelos por proveedor y estado del Vault. Solo ADMIN, por el Gateway. */
@RestController
@RequestMapping("${app.api.private-path}/admin")
public class ProviderCredentialAdminController {
  /** Scope de servicio que acepta el contrato de estas rutas. */
  private static final String SERVICE_SCOPE = "llm.golden-set.manage";


  /** Authorization rule for these endpoints. */
  private static final String AUTHZ_PERMISSION_LLM_PROVIDER_WRITE = "llm.provider.write";
  /** Reglas de mantenimiento de proveedores. */
  private final ProviderCredentialAdminService service;
  /** Alta manual auditada de límites de un modelo. */
  private final DeploymentCapabilityLimitsService limits;

  /** Exige un usuario ADMIN (o el servicio delegante). */
  private final GoldenSetAuthorization authorization;

  /** @param serviceParam mantenimiento de proveedores
   * @param limitsParam alta manual de límites
   * @param authorizationParam autorización ADMIN */
  public ProviderCredentialAdminController(
      ProviderCredentialAdminService serviceParam, DeploymentCapabilityLimitsService limitsParam,
      GoldenSetAuthorization authorizationParam) {
    this.service = serviceParam;
    this.limits = limitsParam;
    this.authorization = authorizationParam;
  }

  /** Editar nombre o configuración (por ejemplo la URL) sin tocar la key.
   * @param id proveedor
   * @param request nombre y/o configuración nuevos
   * @return la tarjeta actualizada */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_PROVIDER_WRITE,
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PatchMapping("/provider-credentials/{id}")
  public CredentialSummaryResponse update(@PathVariable UUID id, @RequestBody UpdateCredential request) {
    var actor = authorization.requirePermittedAccountOrService();
    return card(service.update(null, id,
        new ProviderCredentialAdminService.CredentialEdit(request.displayName(), request.configuration()),
        actor.delegatedUserId()));
  }

  /** "Probar y rotar": si el proveedor rechaza la key nueva, sigue la actual.
   * @param id proveedor
   * @param request secretos nuevos
   * @return la tarjeta con la máscara y la fecha de rotación nuevas */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_PROVIDER_WRITE,
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PutMapping("/provider-credentials/{id}/secret")
  public CredentialSummaryResponse rotate(@PathVariable UUID id, @Valid @RequestBody RotateSecret request) {
    var actor = authorization.requirePermittedAccountOrService();
    return card(service.rotate(null, id, request.secrets(), actor.delegatedUserId()));
  }

  /** "Probar conexión" del alta, antes de guardar: no guarda nada.
   * @param request protocolo, configuración y secretos a probar
   * @return latencia y modelos que ofrece el proveedor */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_PROVIDER_WRITE,
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PostMapping("/provider-credentials/connection-test")
  public ConnectionTestResponse testNew(@Valid @RequestBody ConnectionTestRequest request) {
    authorization.requirePermittedAccountOrService();
    return response(service.testConnection(
        request.providerKey(),
        request.configuration() == null ? Map.of() : request.configuration(),
        request.secrets() == null ? Map.of() : request.secrets()));
  }

  /** "Probar conexión" de un proveedor ya cargado, con su key del Vault.
   * @param id proveedor
   * @return latencia y modelos que ofrece el proveedor */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_PROVIDER_WRITE,
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PostMapping("/provider-credentials/{id}/connection-test")
  public ConnectionTestResponse testExisting(@PathVariable UUID id) {
    authorization.requirePermittedAccountOrService();
    return response(service.testConnection(null, id));
  }

  /** Registra un modelo del proveedor para asignarlo; hasta 3 por proveedor.
   * @param id proveedor
   * @param request modelo y tipo
   * @return el modelo registrado */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_PROVIDER_WRITE,
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PostMapping("/provider-credentials/{id}/models")
  public CredentialSummaryResponse.Model registerModel(
      @PathVariable UUID id, @Valid @RequestBody RegisterModel request) {
    authorization.requirePermittedAccountOrService();
    var saved = service.registerModel(null, id, request.modelId(), request.kind());
    return new CredentialSummaryResponse.Model(saved.id(), saved.modelId(), saved.kind());
  }

  /** Quita un modelo registrado que ninguna función usa (409 si alguna lo usa).
   * @param id modelo registrado */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_PROVIDER_WRITE,
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @DeleteMapping("/model-deployments/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void removeModel(@PathVariable UUID id) {
    authorization.requirePermittedAccountOrService();
    service.removeModel(null, id);
  }

  /** Sets or clears the request size limit that the pre-call guard enforces
   * for a platform deployment ({@code max_request_tokens}; {@code null} removes
   * it).
   * @param id registered model (deployment)
   * @param request new limit
   * @return the limit now in force */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_PROVIDER_WRITE,
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PutMapping("/model-deployments/{id}/request-limit")
  public RequestLimit replaceRequestLimit(@PathVariable UUID id, @Valid @RequestBody RequestLimit request) {
    var actor = authorization.requirePermittedAccountOrService();
    return new RequestLimit(service.replaceRequestLimit(id, request.maxRequestTokens(), actor.delegatedUserId()));
  }

  /** Alta manual auditada de los límites de un modelo (source MANUAL).
   * @param credentialId proveedor dueño del modelo
   * @param deploymentId modelo registrado
   * @param request ventana, tokenizer y motivo
   * @return el snapshot guardado */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_PROVIDER_WRITE,
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @PutMapping("/provider-credentials/{credentialId}/deployments/{deploymentId}/capability-limits")
  public CapabilityLimitsResponse declareCapabilityLimits(
      @PathVariable UUID credentialId, @PathVariable UUID deploymentId,
      @Valid @RequestBody CapabilityLimitsRequest request) {
    var actor = requireDeclaringUser();
    var saved = limits.declare(credentialId, deploymentId,
        new DeploymentCapabilityLimitsService.Declaration(
            request.contextWindowTokens(), request.tokenizerId(), request.reason()),
        actor);
    return CapabilityLimitsResponse.from(saved);
  }

  /** Quita la declaración manual y deja el modelo "sin certificar".
   * @param credentialId proveedor dueño del modelo
   * @param deploymentId modelo registrado */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = AUTHZ_PERMISSION_LLM_PROVIDER_WRITE,
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @DeleteMapping("/provider-credentials/{credentialId}/deployments/{deploymentId}/capability-limits")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void clearCapabilityLimits(@PathVariable UUID credentialId, @PathVariable UUID deploymentId) {
    limits.clear(credentialId, deploymentId, requireDeclaringUser());
  }

  // La auditoría exige un usuario real (audit_events.actor_user_id es NOT NULL).
  private CallerIdentity requireDeclaringUser() {
    var actor = authorization.requirePermittedAccountOrService();
    if (actor.delegatedUserId() == null) {
      throw LlmErrorCode.FORBIDDEN.exception("Se requiere un administrador identificado");
    }
    return actor;
  }

  /** Línea de estado: dónde se guardan las keys y si el Vault responde.
   * @return almacén y disponibilidad */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = "llm.provider.read",
      legacyRoles = {ADMIN_ROLE},
      serviceScopes = {SERVICE_SCOPE})
  @GetMapping("/secret-store/status")
  public SecretStoreStatusResponse status() {
    authorization.requirePermittedAccountOrService();
    var status = service.status();
    return new SecretStoreStatusResponse(status.store(), status.reachable());
  }

  private CredentialSummaryResponse card(ProviderCredentialAdminService.CredentialView view) {
    return new CredentialSummaryResponse(
        view.id(), view.providerKey(), view.displayName(), view.configuration(), view.mask(), view.state(),
        view.createdAt(), view.rotatedAt(),
        service.models(view.id()).stream()
            .map(m -> CredentialSummaryResponse.Model.withLimits(m.id(), m.modelId(), m.kind(), m.limitsSource())).toList(),
        service.usages(view.id()).stream()
            .map(u -> new CredentialSummaryResponse.Usage(
                u.function(), u.role(), u.deploymentId(), u.modelId(), u.courseCohortId()))
            .toList(),
        null);
  }

  private static ConnectionTestResponse response(ProviderCredentialAdminService.ConnectionResult result) {
    return new ConnectionTestResponse(result.latencyMs(), result.models().stream()
        .map(m -> new DiscoveredModel(m.modelId(), m.displayName(), m.kind(), m.recommendedFor())).toList());
  }

  /** @param displayName nombre nuevo, o nulo para conservarlo
   * @param configuration configuración nueva, o nula para conservarla */
  public record UpdateCredential(
      @JsonProperty("display_name") String displayName, Map<String, String> configuration) { }

  /** @param secrets secretos nuevos (solo escritura) */
  public record RotateSecret(@NotNull Map<String, String> secrets) { }

  /** @param providerKey protocolo instalado
   * @param configuration configuración pública
   * @param secrets secretos a probar; no se guardan */
  public record ConnectionTestRequest(
      @NotBlank @JsonProperty("provider_key") String providerKey, Map<String, String> configuration,
      Map<String, String> secrets) { }

  /** @param modelId modelo del proveedor
   * @param kind chat, embedding o moderation; nulo lo infiere del nombre */
  public record RegisterModel(@NotBlank @JsonProperty("model_id") String modelId, String kind) { }

  /** @param latencyMs cuánto tardó el proveedor
   * @param models modelos que ofrece */
  public record ConnectionTestResponse(@JsonProperty("latency_ms") long latencyMs, List<DiscoveredModel> models) { }

  /** @param modelId modelo del proveedor
   * @param displayName nombre visible
   * @param kind {@code chat}, {@code embedding} o {@code moderation}
   * @param recommendedFor funciones para las que es el recomendado; se omite
   *     si ninguna */
  public record DiscoveredModel(
      @JsonProperty("model_id") String modelId, @JsonProperty("display_name") String displayName, String kind,
      @JsonProperty("recommended_for") @JsonInclude(JsonInclude.Include.NON_EMPTY) List<String> recommendedFor) { }

  /** @param maxRequestTokens largest estimated input plus requested output
   * tokens a single
   *     request may carry; {@code null} means no limit configured */
  public record RequestLimit(
      @Positive @JsonProperty("max_request_tokens") @JsonInclude(JsonInclude.Include.ALWAYS) Integer maxRequestTokens) { }

  // Cuerpo del alta manual: ventana, tokenizer soportado y motivo auditado.
  public record CapabilityLimitsRequest(
      @NotNull @Min(DeploymentCapabilityLimitsService.MIN_CONTEXT_WINDOW_TOKENS)
      @Max(DeploymentCapabilityLimitsService.MAX_CONTEXT_WINDOW_TOKENS) @JsonProperty("context_window_tokens") Integer contextWindowTokens,
      @NotBlank @JsonProperty("tokenizer_id") String tokenizerId,
      @NotBlank @Size(min = DeploymentCapabilityLimitsService.MIN_REASON_LENGTH,
          max = DeploymentCapabilityLimitsService.MAX_REASON_LENGTH) String reason) { }

  // Snapshot guardado por el alta manual; source es siempre MANUAL.
  public record CapabilityLimitsResponse(
      @JsonProperty("context_window_tokens") long contextWindowTokens,
      @JsonProperty("tokenizer_id") String tokenizerId,
      @JsonProperty("snapshot_version") String snapshotVersion, String signature,
      @JsonProperty("observed_at") java.time.Instant observedAt, String source,
      @JsonProperty("declared_by_user_id") UUID declaredByUserId, String reason) {
    static CapabilityLimitsResponse from(DeploymentCapabilityLimitsService.LimitsSnapshot saved) {
      return new CapabilityLimitsResponse(saved.contextWindowTokens(), saved.tokenizerId(),
          saved.snapshotVersion(), saved.signature(), saved.observedAt(), saved.source(),
          saved.declaredByUserId(), saved.reason());
    }
  }

  /** @param store {@code VAULT} o {@code LOCAL}
   * @param reachable si responde */
  public record SecretStoreStatusResponse(String store, boolean reachable) { }
}
