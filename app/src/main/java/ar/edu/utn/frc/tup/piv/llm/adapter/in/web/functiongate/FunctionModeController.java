package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.functiongate;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;

import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.HumanPrincipalSupport;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.functiongate.FunctionModePort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.FunctionMode;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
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
  private static final List<ModelFunction> FUNCTIONS = List.of(ModelFunction.TUTOR,
      ModelFunction.CODE_AGENT, ModelFunction.MODERATOR);
  private final FunctionModePort modes;
  private final OrganizationScopeContext organizations;

  public FunctionModeController(FunctionModePort modes, OrganizationScopeContext organizations) {
    this.modes = modes;
    this.organizations = organizations;
  }

  @RequirePermission(value = "llm.catalog.read", legacyRoles = {ADMIN_ROLE})
  @GetMapping
  public Listing list() {
    HumanPrincipalSupport.requireUser();
    UUID org = organizations.requireOrganizationId();
    return new Listing(FUNCTIONS.stream().map(function -> modes.find(org, function)
        .map(FunctionModeController::view).orElseGet(() -> new View(key(function),
            FunctionMode.ORGANIZATION, null, null))).toList());
  }

  @RequirePermission(value = "llm.catalog.write", legacyRoles = {ADMIN_ROLE})
  @PutMapping("/{function}")
  public View put(@PathVariable String function, @RequestBody Input body) {
    ModelFunction parsed = FUNCTIONS.stream().filter(f -> key(f).equals(function)).findFirst()
        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    FunctionMode mode;
    try {
      mode = FunctionMode.valueOf(body.mode());
    } catch (IllegalArgumentException | NullPointerException exception) {
      throw invalidMode();
    }
    if (parsed == ModelFunction.MODERATOR && mode == FunctionMode.TEACHER_KEY_ONLY) {
      throw invalidMode();
    }
    UUID actor = HumanPrincipalSupport.requireUser().delegatedUserId();
    return view(modes.save(organizations.requireOrganizationId(), parsed, mode, actor));
  }

  private static RuntimeException invalidMode() {
    return CatalogCodes.unprocessable("Modo invalido", "mode", CatalogCodes.VALIDATION_INVALID_VALUE, Map.of());
  }

  private static View view(FunctionModePort.Entry entry) {
    return new View(key(entry.function()), entry.mode(), entry.updatedAt(), entry.updatedBy());
  }
  private static String key(ModelFunction function) { return function.name().toLowerCase(Locale.ROOT); }
  public record Input(String mode) { }
  public record Listing(List<View> functions) { }
  public record View(String function, FunctionMode mode, @JsonProperty("updated_at") Instant updatedAt,
      @JsonProperty("updated_by") UUID updatedBy) { }
}
