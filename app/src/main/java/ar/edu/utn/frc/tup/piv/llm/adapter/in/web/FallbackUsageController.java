package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GatewayIdentitySupport;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.HumanPrincipalSupport;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FallbackUsagePort.Row;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FallbackUsageService;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Informe de uso del respaldo con la key de la organización (ADR-032).
 * Solo ADMIN, de la organización del request; sin datos de alumnos.
 */
@RestController
@RequestMapping("${app.api.private-path}/function-policies/fallback-usage")
public class FallbackUsageController {
  /** Scope de servicio que acepta el contrato de esta ruta. */
  private static final String SERVICE_SCOPE = "llm.model-assignment.manage";
  /** Permiso de lectura del catálogo. */
  private static final String READ = "llm.catalog.read";

  /** Casos de uso del informe. */
  private final FallbackUsageService service;
  /** Organización del request. */
  private final OrganizationScopeContext organizations;
  /** Identificador del servicio administrativo confiable. */
  private final String trustedService;
  /** Scope de autorización requerido. */
  private final String requiredScope;
  /** Servicios que pueden delegar el rol ADMIN. */
  private final Set<String> adminDelegatingServices;

  /**
   * @param serviceParam casos de uso del informe
   * @param organizationsParam organización del request
   * @param trustedServiceParam id del servicio confiable
   * @param requiredScopeParam scope requerido
   * @param adminDelegatingServicesParam servicios que delegan ADMIN (coma)
   */
  public FallbackUsageController(FallbackUsageService serviceParam, OrganizationScopeContext organizationsParam,
      @Value("${llm.gateway.trusted-service}") String trustedServiceParam,
      @Value("${llm.gateway.model-assignment-required-scope}") String requiredScopeParam,
      @Value("${llm.gateway.admin-delegating-services:}") String adminDelegatingServicesParam) {
    this.service = serviceParam;
    this.organizations = organizationsParam;
    this.trustedService = trustedServiceParam;
    this.requiredScope = requiredScopeParam;
    this.adminDelegatingServices = GatewayIdentitySupport.parseServices(adminDelegatingServicesParam);
  }

  /**
   * @param function función a ver (admite minúsculas); sin ella, todas
   * @param from primer día de actividad (ISO, inclusivo)
   * @param to último día de actividad (ISO, inclusivo)
   * @return un renglón por curso, función y período del tope
   */
  @ar.edu.utn.frc.tup.p4.authz.RequirePermission(
      value = READ, legacyRoles = {ADMIN_ROLE}, serviceScopes = {SERVICE_SCOPE})
  @GetMapping
  public Report usage(@RequestParam(required = false) String function,
      @RequestParam(required = false) String from, @RequestParam(required = false) String to) {
    authorize();
    LocalDate start = date(from, "from");
    LocalDate end = date(to, "to");
    if (start != null && end != null && start.isAfter(end)) {
      throw CatalogCodes.unprocessable("from no puede ser posterior a to", "from",
          CatalogCodes.VALIDATION_OUT_OF_RANGE, Map.of("to", end.toString()));
    }
    return new Report(service.report(organizations.organizationFilter(), function(function), start, end).stream()
        .map(FallbackUsageController::toItem).toList());
  }

  private void authorize() {
    if (HumanPrincipalSupport.isHumanCaller()) {
      HumanPrincipalSupport.requireUser();
      return;
    }
    GatewayIdentitySupport.requireAdminAndScope(trustedService, requiredScope, adminDelegatingServices);
  }

  private static ModelFunction function(String raw) {
    if (raw == null || raw.isBlank()) {
      return null;
    }
    String normalized = raw.trim().toUpperCase(Locale.ROOT);
    return java.util.Arrays.stream(ModelFunction.values())
        .filter(candidate -> candidate.name().equals(normalized))
        .findFirst()
        .orElseThrow(() -> CourseModelAssignmentController.unknownFunction(raw, "function", null));
  }

  private static LocalDate date(String raw, String field) {
    if (raw == null || raw.isBlank()) {
      return null;
    }
    try {
      return LocalDate.parse(raw.trim());
    } catch (DateTimeParseException invalid) {
      throw CatalogCodes.unprocessable(field + " debe ser una fecha ISO (AAAA-MM-DD)", field,
          CatalogCodes.VALIDATION_INVALID_FORMAT, Map.of(), invalid);
    }
  }

  private static Item toItem(Row row) {
    return new Item(row.function().toUpperCase(Locale.ROOT), row.courseId(), row.period(), row.callsFallback(),
        row.spentUsd(), row.capUsd());
  }

  /** @param items renglones del informe */
  public record Report(List<Item> items) { }

  /**
   * @param function función
   * @param courseId curso
   * @param period período del tope
   * @param callsFallback llamadas ORG_FALLBACK del período
   * @param spentUsd gasto de respaldo liquidado del período
   * @param capUsd tope configurado, ausente si no tiene
   */
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public record Item(String function, @JsonProperty("course_id") UUID courseId, String period,
      @JsonProperty("calls_fallback") long callsFallback, @JsonProperty("spent_usd") BigDecimal spentUsd,
      @JsonProperty("cap_usd") BigDecimal capUsd) { }
}
