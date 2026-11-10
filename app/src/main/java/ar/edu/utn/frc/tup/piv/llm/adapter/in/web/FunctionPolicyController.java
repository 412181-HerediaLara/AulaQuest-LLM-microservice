package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GatewayIdentitySupport;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.HumanPrincipalSupport;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionPolicyAdminService;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionPolicyAdminService.Change;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionPolicyAdminService.Dependent;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionPolicyAdminService.Impact;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionPolicyAdminService.PolicyView;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FallbackCapPeriod;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionAvailabilityPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionMode;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionPolicyHistoryEntry;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.PendingModeChange;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Política de disponibilidad de cada función de IA de la organización del
 * request (ADR-032): modo, respaldo, cambio programado, impacto e historial.
 * Solo mapea; las reglas viven en {@link FunctionPolicyAdminService}.
 */
@RestController
@RequestMapping("${app.api.private-path}/function-policies")
public class FunctionPolicyController {
  /** Nombre JSON del respaldo con la key de la organización. */
  private static final String FALLBACK_TO_ORGANIZATION = "fallback_to_organization";
  /** Nombre JSON del período del tope de respaldo. */
  private static final String FALLBACK_CAP_PERIOD = "fallback_cap_period";
  /** Scope de servicio que acepta el contrato de estas rutas. */
  private static final String SERVICE_SCOPE = "llm.model-assignment.manage";
  /** Permiso de lectura del catálogo. */
  private static final String READ = "llm.catalog.read";
  /** Permiso de escritura del catálogo. */
  private static final String WRITE = "llm.catalog.write";

  /** Casos de uso de la política. */
  private final FunctionPolicyAdminService service;
  /** Organización del request. */
  private final OrganizationScopeContext organizations;
  /** Identificador del servicio administrativo confiable. */
  private final String trustedService;
  /** Scope de autorización requerido. */
  private final String requiredScope;
  /** Servicios que pueden delegar el rol ADMIN. */
  private final Set<String> adminDelegatingServices;

  /**
   * @param serviceParam casos de uso de la política
   * @param organizationsParam organización del request
   * @param trustedServiceParam id del servicio confiable
   * @param requiredScopeParam scope requerido
   * @param adminDelegatingServicesParam servicios que delegan ADMIN (coma)
   */
  public FunctionPolicyController(FunctionPolicyAdminService serviceParam,
      OrganizationScopeContext organizationsParam,
      @Value("${llm.gateway.trusted-service}") String trustedServiceParam,
      @Value("${llm.gateway.model-assignment-required-scope}") String requiredScopeParam,
      @Value("${llm.gateway.admin-delegating-services:}") String adminDelegatingServicesParam) {
    this.service = serviceParam;
    this.organizations = organizationsParam;
    this.trustedService = trustedServiceParam;
    this.requiredScope = requiredScopeParam;
    this.adminDelegatingServices = GatewayIdentitySupport.parseServices(adminDelegatingServicesParam);
  }

  /** @return una política por función; las sin fila, con el default */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = READ, legacyRoles = {ADMIN_ROLE}, serviceScopes = {SERVICE_SCOPE})
  @GetMapping
  public PolicyList list() {
    authorize();
    return new PolicyList(service.list(organizations.organizationFilter()).stream()
        .map(FunctionPolicyController::toResponse).toList());
  }

  /**
   * @param function función (admite minúsculas)
   * @param body cambio pedido
   * @param ifMatch versión leída; sin ella se usa la vigente
   * @return la política resultante
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = WRITE, legacyRoles = {ADMIN_ROLE}, serviceScopes = {SERVICE_SCOPE})
  @PutMapping("/{function}")
  public PolicyResponse change(@PathVariable String function, @RequestBody ChangeRequest body,
      @RequestHeader(value = "If-Match", required = false) Integer ifMatch) {
    CallerIdentity actor = authorize();
    ModelFunction parsed = parse(function);
    return toResponse(service.change(organizations.organizationFilter(), parsed, body.toCommand(),
        actor.delegatedUserId(), ifMatch));
  }

  /**
   * @param function función (admite minúsculas)
   * @param mode modo a simular
   * @return el impacto de cambiar la función a ese modo
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = READ, legacyRoles = {ADMIN_ROLE}, serviceScopes = {SERVICE_SCOPE})
  @GetMapping("/{function}/impact")
  public ImpactResponse impact(@PathVariable String function, @RequestParam String mode) {
    authorize();
    return toResponse(service.impact(organizations.organizationFilter(), parse(function), parseMode(mode)));
  }

  /**
   * @param function función (admite minúsculas)
   * @param reason motivo de la cancelación, opcional
   * @return la política sin cambio programado
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = WRITE, legacyRoles = {ADMIN_ROLE}, serviceScopes = {SERVICE_SCOPE})
  @DeleteMapping("/{function}/pending")
  public PolicyResponse cancelPending(@PathVariable String function,
      @RequestParam(required = false) String reason) {
    CallerIdentity actor = authorize();
    return toResponse(service.cancelPending(organizations.organizationFilter(), parse(function),
        actor.delegatedUserId(), reason));
  }

  /**
   * @param function función (admite minúsculas)
   * @return el historial, del más nuevo al más viejo
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = READ, legacyRoles = {ADMIN_ROLE}, serviceScopes = {SERVICE_SCOPE})
  @GetMapping("/{function}/history")
  public HistoryList history(@PathVariable String function) {
    authorize();
    return new HistoryList(service.history(organizations.organizationFilter(), parse(function)).stream()
        .map(FunctionPolicyController::toResponse).toList());
  }

  private CallerIdentity authorize() {
    if (HumanPrincipalSupport.isHumanCaller()) {
      return HumanPrincipalSupport.requireUser();
    }
    return GatewayIdentitySupport.requireAdminAndScope(trustedService, requiredScope, adminDelegatingServices);
  }

  /**
   * La ruta acepta minúsculas, como {@code model-assignments}.
   *
   * @param raw valor del segmento de ruta
   * @return la función correspondiente
   */
  private static ModelFunction parse(String raw) {
    String normalized = raw.toUpperCase(Locale.ROOT);
    ModelFunction parsed = java.util.Arrays.stream(ModelFunction.values())
        .filter(candidate -> candidate.name().equals(normalized))
        .findFirst()
        .orElseThrow(() -> CourseModelAssignmentController.unknownFunction(raw, "function", null));
    if (!FunctionPolicyAdminService.managedFunctions().contains(parsed)) {
      throw LlmErrorCode.LLM_FUNCTION_POLICY_INVALID.exception(
          "La moderación social es de toda la plataforma y no tiene política", Map.of("function", parsed.name()));
    }
    return parsed;
  }

  private static CodedException invalidValue(String detail, Map<String, Object> params, Throwable cause) {
    return new CodedException(LlmErrorCode.LLM_FUNCTION_POLICY_INVALID.name(), detail, params, List.of(), cause);
  }

  private static FunctionMode parseMode(String raw) {
    try {
      return FunctionMode.valueOf(raw.toUpperCase(Locale.ROOT));
    } catch (IllegalArgumentException invalid) {
      throw invalidValue("Modo desconocido: " + raw,
          Map.of("field", "mode", "allowed", List.of(FunctionMode.values()).stream().map(Enum::name).toList()),
          invalid);
    }
  }

  private static PolicyResponse toResponse(PolicyView view) {
    FunctionAvailabilityPolicy policy = view.policy();
    PendingModeChange pending = policy.pending();
    return new PolicyResponse(policy.function().name(),
        policy.mode() == null ? null : policy.mode().name(), policy.fallbackToOrganization(),
        policy.fallbackCapUsd(), policy.fallbackCapPeriod() == null ? null : policy.fallbackCapPeriod().name(),
        policy.aiHoldHours(),
        pending == null ? null : pending.mode().name(),
        pending == null ? null : pending.effectiveAt(),
        pending == null ? null : pending.requestedBy(),
        pending == null ? null : pending.requestedAt(),
        policy.version(), policy.updatedBy(), policy.updatedAt(), view.defaulted());
  }

  private static ImpactResponse toResponse(Impact impact) {
    return new ImpactResponse(impact.function().name(), impact.mode().name(), impact.coursesAffected(),
        impact.coursesWithoutTutor(),
        impact.dependents().stream().map(FunctionPolicyController::toResponse).toList(),
        impact.teacherKeysAffected());
  }

  private static DependentResponse toResponse(Dependent dependent) {
    return new DependentResponse(dependent.function().name(), dependent.courses());
  }

  private static HistoryResponse toResponse(FunctionPolicyHistoryEntry entry) {
    return new HistoryResponse(entry.action().name(), entry.newMode() == null ? null : entry.newMode().name(),
        entry.effectiveAt(), entry.fallbackToOrganization(), entry.fallbackCapUsd(),
        entry.fallbackCapPeriod() == null ? null : entry.fallbackCapPeriod().name(), entry.aiHoldHours(),
        entry.reason(), entry.actor(), entry.at());
  }

  // Cuerpo del PUT (adenda §1.2). Los enums viajan como texto para que un
  // valor desconocido sea 422 LLM_FUNCTION_POLICY_INVALID y no un 400; los
  // campos son los de Change.
  public record ChangeRequest(
      String mode,
      @JsonProperty("effective_at") Instant effectiveAt,
      @JsonProperty(FALLBACK_TO_ORGANIZATION) Boolean fallbackToOrganization,
      @JsonProperty("fallback_cap_usd") BigDecimal fallbackCapUsd,
      @JsonProperty(FALLBACK_CAP_PERIOD) String fallbackCapPeriod,
      @JsonProperty("ai_hold_hours") Integer aiHoldHours,
      @JsonProperty("acknowledge_dependents") Boolean acknowledgeDependents,
      String reason) {

    Change toCommand() {
      if (fallbackToOrganization == null) {
        throw LlmErrorCode.LLM_FUNCTION_POLICY_INVALID.exception("fallback_to_organization es obligatorio",
            Map.of("field", FALLBACK_TO_ORGANIZATION));
      }
      return new Change(enumOf(FunctionMode.class, mode, "mode"), effectiveAt, fallbackToOrganization,
          fallbackCapUsd, enumOf(FallbackCapPeriod.class, fallbackCapPeriod, FALLBACK_CAP_PERIOD), aiHoldHours,
          Boolean.TRUE.equals(acknowledgeDependents), reason);
    }

    private static <E extends Enum<E>> E enumOf(Class<E> type, String raw, String field) {
      if (raw == null || raw.isBlank()) {
        return null;
      }
      try {
        return Enum.valueOf(type, raw.trim().toUpperCase(Locale.ROOT));
      } catch (IllegalArgumentException invalid) {
        throw invalidValue("Valor desconocido en " + field + ": " + raw, Map.of("field", field), invalid);
      }
    }
  }

  /** @param items una política por función */
  public record PolicyList(List<PolicyResponse> items) { }

  // Política de una función (adenda §1.1): modo, respaldo, retención, el
  // cambio programado (pending_*), versión, quién y cuándo, e is_default
  // (propuesto): true si la función no tiene fila guardada.
  @JsonInclude(JsonInclude.Include.ALWAYS)
  public record PolicyResponse(
      String function,
      String mode,
      @JsonProperty(FALLBACK_TO_ORGANIZATION) boolean fallbackToOrganization,
      @JsonProperty("fallback_cap_usd") BigDecimal fallbackCapUsd,
      @JsonProperty(FALLBACK_CAP_PERIOD) String fallbackCapPeriod,
      @JsonProperty("ai_hold_hours") int aiHoldHours,
      @JsonProperty("pending_mode") String pendingMode,
      @JsonProperty("pending_effective_at") Instant pendingEffectiveAt,
      @JsonProperty("pending_requested_by") UUID pendingRequestedBy,
      @JsonProperty("pending_requested_at") Instant pendingRequestedAt,
      int version,
      @JsonProperty("updated_by") UUID updatedBy,
      @JsonProperty("updated_at") Instant updatedAt,
      @JsonProperty("is_default") boolean defaulted) { }

  /** @param function función consultada
   * @param mode modo simulado
   * @param coursesAffected cursos cuya función cambia de comportamiento
   * @param coursesWithoutTutor cursos sin tutor ni agente; solo MODERATOR
   * @param dependentFunctions funciones que dependen de esta
   * @param teacherKeysAffected activaciones de docentes que dejan de usarse */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public record ImpactResponse(
      String function,
      String mode,
      @JsonProperty("courses_affected") int coursesAffected,
      @JsonProperty("courses_without_tutor") Integer coursesWithoutTutor,
      @JsonProperty("dependent_functions") List<DependentResponse> dependentFunctions,
      @JsonProperty("teacher_keys_affected") int teacherKeysAffected) { }

  /** @param function función dependiente
   * @param courses cursos alcanzados */
  public record DependentResponse(String function, int courses) { }

  /** @param items cambios, del más nuevo al más viejo */
  public record HistoryList(List<HistoryResponse> items) { }

  // Registro del historial (adenda §1.5): acción, modo, fecha efectiva,
  // respaldo, retención, motivo y quién lo hizo (nulo si lo aplicó el sistema).
  public record HistoryResponse(
      String action,
      String mode,
      @JsonProperty("effective_at") Instant effectiveAt,
      @JsonProperty(FALLBACK_TO_ORGANIZATION) boolean fallbackToOrganization,
      @JsonProperty("fallback_cap_usd") BigDecimal fallbackCapUsd,
      @JsonProperty(FALLBACK_CAP_PERIOD) String fallbackCapPeriod,
      @JsonProperty("ai_hold_hours") int aiHoldHours,
      String reason,
      @JsonProperty("changed_by") UUID changedBy,
      @JsonProperty("changed_at") Instant changedAt) { }
}
