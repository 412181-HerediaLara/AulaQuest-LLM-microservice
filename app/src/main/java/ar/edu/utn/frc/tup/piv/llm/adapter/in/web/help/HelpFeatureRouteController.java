package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.help;

import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GatewayUserSupport;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.HumanPrincipalSupport;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles;
import ar.edu.utn.frc.tup.piv.llm.application.service.help.HelpFeatureRouteService;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpInvalidParameterException;
import jakarta.validation.Valid;
import java.util.regex.Pattern;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Gestión de la ruta de pantalla de cada guía (plataforma). */
@RestController
@RequestMapping("${app.api.private-path}/v1/help/routes")
public class HelpFeatureRouteController {

  /** Formato de la clave de funcionalidad. */
  private static final Pattern FEATURE_NUMBER = Pattern.compile("^\\d{1,3}\\.\\d{1,3}$");

  /** Servicio de rutas. */
  private final HelpFeatureRouteService service;

  /**
   * @param serviceParam servicio de rutas
   */
  public HelpFeatureRouteController(HelpFeatureRouteService serviceParam) {
    this.service = serviceParam;
  }

  /**
   * @param audience audiencia
   * @param paging páginas pedidas, opcionales
   * @return guías del manual activo con su ruta y huérfanas
   */
  @RequirePermission(value = "llm.help-manual.read", legacyRoles = {LegacyRoles.PLATFORM_SUPER_ADMIN_ROLE})
  @GetMapping
  public ResponseEntity<HelpFeatureRouteResponse> list(
      @RequestParam("audience") String audience, @ModelAttribute HelpRoutePageParameters paging) {
    GatewayUserSupport.requireHumanAccount();
    HelpAudience parsed = parseAudience(audience);
    return ResponseEntity.ok(HelpFeatureRouteResponse.fromDomain(
        service.list(parsed, paging.items(), paging.orphans())));
  }

  /**
   * @param audience audiencia
   * @param version versión del manual listado
   * @param request lote de rutas
   * @return listado resultante
   */
  @RequirePermission(value = "llm.help-manual.write", legacyRoles = {LegacyRoles.PLATFORM_SUPER_ADMIN_ROLE})
  @PutMapping("/{audience}")
  public ResponseEntity<HelpFeatureRouteResponse> save(
      @PathVariable String audience, @Valid @RequestBody HelpFeatureRouteRequest request,
      @RequestParam("manual_version") int version) {
    GatewayUserSupport.requireHumanAccount();
    HelpAudience parsed = parseAudience(audience);
    var entries = request.items().stream()
        .map(e -> new HelpFeatureRouteService.Entry(e.featureNumber(), e.route())).toList();
    var userId = HumanPrincipalSupport.requireUser().delegatedUserId();
    return ResponseEntity.ok(HelpFeatureRouteResponse.fromDomain(service.save(parsed, entries, userId, version)));
  }

  /**
   * @param audience audiencia
   * @param version versión del manual listado
   * @param featureNumber número de la guía
   * @return 204
   */
  @RequirePermission(value = "llm.help-manual.write", legacyRoles = {LegacyRoles.PLATFORM_SUPER_ADMIN_ROLE})
  @DeleteMapping("/{audience}/{featureNumber}")
  public ResponseEntity<Void> delete(@PathVariable String audience, @PathVariable String featureNumber,
      @RequestParam("manual_version") int version) {
    GatewayUserSupport.requireHumanAccount();
    HelpAudience parsed = parseAudience(audience);
    if (!FEATURE_NUMBER.matcher(featureNumber).matches()) {
      throw new HelpInvalidParameterException("featureNumber debe tener el formato N.M (ej. 12.3)");
    }
    service.delete(parsed, featureNumber, version);
    return ResponseEntity.noContent().build();
  }

  /** Borra una ruta por título, incluida una huérfana.
   * @param audience audiencia de la guía
   * @param title título de la guía
   * @return respuesta sin contenido
   */
  @RequirePermission(value = "llm.help-manual.write", legacyRoles = {LegacyRoles.PLATFORM_SUPER_ADMIN_ROLE})
  @DeleteMapping("/{audience}")
  public ResponseEntity<Void> deleteByTitle(@PathVariable String audience, @RequestParam String title) {
    GatewayUserSupport.requireHumanAccount();
    if (title.isBlank()) {
      throw new HelpInvalidParameterException("title es obligatorio");
    }
    service.deleteByTitle(parseAudience(audience), title);
    return ResponseEntity.noContent().build();
  }

  private static HelpAudience parseAudience(String value) {
    try {
      return HelpAudience.fromName(value);
    } catch (IllegalArgumentException e) {
      throw new HelpInvalidParameterException("audience no reconocida: " + value, e);
    }
  }
}
