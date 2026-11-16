package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.functiongate;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;

import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.HumanPrincipalSupport;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionPolicyAdminService;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.FunctionMode;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionAvailabilityPolicy;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Administration of the organization function modes. */
@RestController
@RequestMapping("${app.api.private-path}/admin/function-modes")
public class FunctionModeController {
  /** Functions whose mode can be configured. */
  private static final List<ModelFunction> FUNCTIONS = List.of(ModelFunction.TUTOR,
      ModelFunction.CODE_AGENT, ModelFunction.MODERATOR);

  /** Política de disponibilidad por función: la fuente de los modos. */
  private final FunctionPolicyAdminService policies;
  /** Resolver of the organization of the request. */
  private final OrganizationScopeContext organizations;

  /**
   * Creates the controller.
   *
   * @param policyService política de disponibilidad por función
   * @param organizationScope resolver of the organization of the request
   */
  public FunctionModeController(FunctionPolicyAdminService policyService,
      OrganizationScopeContext organizationScope) {
    this.policies = policyService;
    this.organizations = organizationScope;
  }

  /**
   * Lists the mode of every configurable function in the caller organization.
   *
   * @return the modes, defaulting to the organization policy
   */
  @RequirePermission(value = "llm.catalog.read", legacyRoles = {ADMIN_ROLE})
  @GetMapping
  public Listing list() {
    HumanPrincipalSupport.requireUser();
    UUID org = organizations.requireOrganizationId();
    return new Listing(policies.list(org).stream().filter(view -> FUNCTIONS.contains(view.policy().function()))
        .map(FunctionModeController::view).toList());
  }

  /**
   * Replaces the mode of a function in the caller organization.
   *
   * @param function function key
   * @param body new mode
   * @return the stored mode
   */
  @RequirePermission(value = "llm.catalog.write", legacyRoles = {ADMIN_ROLE})
  @PutMapping("/{function}")
  public View put(@PathVariable String function, @RequestBody Input body) {
    ModelFunction parsed = FUNCTIONS.stream().filter(f -> key(f).equals(function)).findFirst()
        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    FunctionMode mode = parseMode(body.mode());
    if (mode == null
        || parsed == ModelFunction.MODERATOR && mode == FunctionMode.TEACHER_KEY_ONLY) {
      throw invalidMode();
    }
    UUID actor = HumanPrincipalSupport.requireUser().delegatedUserId();
    UUID org = organizations.requireOrganizationId();
    var current = policies.list(org).stream().filter(view -> view.policy().function() == parsed).findFirst()
        .orElseThrow().policy();
    // ORGANIZATION rige ya; los demás quedan programados.
    var change = new FunctionPolicyAdminService.Change(
        ar.edu.utn.frc.tup.piv.llm.domain.policy.FunctionMode.valueOf(mode.name()), null,
        current.fallbackToOrganization(), current.fallbackCapUsd(), current.fallbackCapPeriod(),
        current.aiHoldHours(), false, "Cambio desde /admin/function-modes");
    return view(policies.change(org, parsed, change, actor, null));
  }

  private static FunctionMode parseMode(String raw) {
    for (FunctionMode candidate : FunctionMode.values()) {
      if (candidate.name().equals(raw)) {
        return candidate;
      }
    }
    return null;
  }

  private static RuntimeException invalidMode() {
    return CatalogCodes.unprocessable("Modo invalido", "mode", CatalogCodes.VALIDATION_INVALID_VALUE, Map.of());
  }

  private static View view(FunctionPolicyAdminService.PolicyView stored) {
    FunctionAvailabilityPolicy policy = stored.policy();
    var pending = policy.pending();
    return new View(key(policy.function()), FunctionMode.valueOf(policy.mode().name()), policy.updatedAt(),
        policy.updatedBy(), pending == null ? null : FunctionMode.valueOf(pending.mode().name()),
        pending == null ? null : pending.effectiveAt());
  }

  private static String key(ModelFunction function) {
    return function.name().toLowerCase(Locale.ROOT);
  }

  /**
   * Request body.
   *
   * @param mode requested mode name
   */
  public record Input(String mode) {
  }

  /**
   * Response with every configurable function.
   *
   * @param functions mode of each function
   */
  public record Listing(List<View> functions) {
  }

  // Modo de una función: clave, modo vigente, última modificación, quién
  // la hizo y, si hay un cambio programado, su modo y cuándo rige.
  public record View(String function, FunctionMode mode, @JsonProperty("updated_at") Instant updatedAt,
      @JsonProperty("updated_by") UUID updatedBy,
      @JsonInclude(JsonInclude.Include.NON_NULL) @JsonProperty("pending_mode") FunctionMode pendingMode,
      @JsonInclude(JsonInclude.Include.NON_NULL) @JsonProperty("pending_effective_at")
      Instant pendingEffectiveAt) {
  }
}
