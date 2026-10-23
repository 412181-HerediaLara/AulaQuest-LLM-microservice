package ar.edu.utn.frc.tup.piv.llm.moderation.api;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.AdminGroup;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.RequireReadOrWrite;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GatewayIdentitySupport;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.HumanPrincipalSupport;
import ar.edu.utn.frc.tup.piv.llm.moderation.api.dto.ModerationProvidersResponse;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.ModerationProvidersStatusService;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Proveedores de la moderación del chat para la tarjeta de solo lectura de
 * Modelos por función. Mismo acceso que las asignaciones de modelo: ADMIN
 * humano por el Gateway, o el servicio administrativo con su scope. */
@RestController
public class ModerationProvidersAdminController {

  /** Ruta bajo el prefijo del Gateway. */
  private static final String PATH = "${app.api.private-path:/api/llm}/admin/moderation/providers";

  /** Consulta del ruteo. */
  private final ModerationProvidersStatusService service;
  /** Identificador del servicio administrativo confiable. */
  private final String trustedService;
  /** Scope requerido al servicio. */
  private final String requiredScope;
  /** Servicios que pueden delegar el rol ADMIN. */
  private final Set<String> adminDelegatingServices;

  /** @param serviceParam consulta del ruteo
   * @param trustedServiceParam id del servicio confiable
   * @param requiredScopeParam scope requerido
   * @param adminDelegatingServicesParam servicios que delegan ADMIN (coma) */
  public ModerationProvidersAdminController(ModerationProvidersStatusService serviceParam,
      @Value("${llm.gateway.trusted-service}") String trustedServiceParam,
      @Value("${llm.gateway.model-assignment-required-scope}") String requiredScopeParam,
      @Value("${llm.gateway.admin-delegating-services:}") String adminDelegatingServicesParam) {
    this.service = serviceParam;
    this.trustedService = trustedServiceParam;
    this.requiredScope = requiredScopeParam;
    this.adminDelegatingServices = GatewayIdentitySupport.parseServices(adminDelegatingServicesParam);
  }

  /** No pensado para extensión.
   * @return modo de ruteo y proveedores en orden, sin claves ni URLs */
  @RequireReadOrWrite(AdminGroup.PROVIDER)
  @GetMapping(PATH)
  public ModerationProvidersResponse providers() {
    if (HumanPrincipalSupport.isHumanCaller()) {
      HumanPrincipalSupport.requireUserWithRole("ADMIN");
    } else {
      GatewayIdentitySupport.requireAdminAndScope(
          trustedService, requiredScope, adminDelegatingServices);
    }
    return ModerationProvidersResponse.from(service.status());
  }
}
