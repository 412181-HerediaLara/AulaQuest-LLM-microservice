package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.help;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GatewayUserSupport;
import ar.edu.utn.frc.tup.piv.llm.application.service.help.HelpFeatureQueryService;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext.OrganizationScopeUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpInvalidParameterException;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Lectura de guías del manual activo (Centro de ayuda). */
@RestController
@RequestMapping("${app.api.private-path}/v1/help/features")
public class HelpFeatureController {

  /** Formato de la clave de funcionalidad (igual que el del parser). */
  private static final Pattern FEATURE_NUMBER = Pattern.compile("^\\d{1,3}\\.\\d{1,3}$");

  /** Servicio de consulta. */
  private final HelpFeatureQueryService queryService;

  /** Resolvedor de audiencia por permisos. */
  private final HelpAudienceResolver audienceResolver;

  /** Contexto de organización de la petición. */
  private final OrganizationScopeContext organizationScope;

  /**
   * @param queryServiceParam servicio de consulta
   * @param audienceResolverParam resolvedor de audiencia
   * @param organizationScopeParam contexto de organización
   */
  public HelpFeatureController(
      HelpFeatureQueryService queryServiceParam,
      HelpAudienceResolver audienceResolverParam,
      OrganizationScopeContext organizationScopeParam) {
    this.queryService = queryServiceParam;
    this.audienceResolver = audienceResolverParam;
    this.organizationScope = organizationScopeParam;
  }

  /**
   * Índice de guías del manual activo de la audiencia del llamador.
   *
   * @param httpRequest petición HTTP
   * @return índice agrupado por capítulo
   */
  // Sin @RequirePermission: hay un código por audiencia.
  // HelpAudienceResolver exige cualquiera de los cuatro (403 si no).
  @GetMapping
  public ResponseEntity<HelpFeatureIndexResponse> index(HttpServletRequest httpRequest) {
    GatewayUserSupport.requireHumanAccount();
    HelpAudience audience = audienceResolver.resolveAudience();
    UUID organizationId = resolveOrganizationId(httpRequest);
    return ResponseEntity.ok(HelpFeatureIndexResponse.fromDomain(queryService.index(audience, organizationId)));
  }

  /**
   * Detalle de una guía.
   *
   * @param featureNumber clave de la guía (ej. 12.3)
   * @param httpRequest petición HTTP
   * @return detalle con apartados, ubicación y guías relacionadas
   */
  @GetMapping("/{featureNumber}")
  public ResponseEntity<HelpFeatureDetailResponse> detail(
      @PathVariable String featureNumber, HttpServletRequest httpRequest) {
    GatewayUserSupport.requireHumanAccount();
    HelpAudience audience = audienceResolver.resolveAudience();
    UUID organizationId = resolveOrganizationId(httpRequest);
    if (!FEATURE_NUMBER.matcher(featureNumber).matches()) {
      throw new HelpInvalidParameterException("featureNumber debe tener el formato N.M (ej. 12.3)");
    }
    return ResponseEntity.ok(
        HelpFeatureDetailResponse.fromDomain(queryService.detail(audience, organizationId, featureNumber)));
  }

  private UUID resolveOrganizationId(HttpServletRequest request) {
    return organizationScope.assertedOrganization(request)
        .or(organizationScope::organizationId)
        .orElseThrow(OrganizationScopeUnavailableException::new);
  }
}
