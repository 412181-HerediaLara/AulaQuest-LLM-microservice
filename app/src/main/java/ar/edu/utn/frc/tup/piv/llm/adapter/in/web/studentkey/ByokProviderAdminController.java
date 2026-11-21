package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.studentkey;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;

import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.HumanPrincipalSupport;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.studentkey.ByokProviderDtos.CreateProviderRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.studentkey.ByokProviderDtos.ProviderItem;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.studentkey.ByokProviderDtos.ProvidersResponse;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.ByokProviderService;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.ByokProviderService.OrganizationProvider;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.ByokProviderService.ProviderDraft;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** El ADMIN carga proveedores compatibles con OpenAI para toda la organización,
 * sin credencial del sistema. */
@RestController
@RequestMapping("${app.api.private-path}/admin/byok-providers")
public class ByokProviderAdminController {
  /** Casos de uso del catálogo. */
  private final ByokProviderService service;
  /** Organización del pedido. */
  private final OrganizationScopeContext organizations;

  /** @param serviceParam casos de uso del catálogo
   * @param organizationsParam organización del pedido */
  public ByokProviderAdminController(ByokProviderService serviceParam, OrganizationScopeContext organizationsParam) {
    this.service = serviceParam;
    this.organizations = organizationsParam;
  }

  /** @return la lista fija y los proveedores vigentes de la organización */
  @RequirePermission(value = "llm.catalog.read", legacyRoles = {ADMIN_ROLE})
  @GetMapping
  public ProvidersResponse list() {
    HumanPrincipalSupport.requireUser();
    return ByokProviderDtos.listing(service.known(),
        service.listOrganization(organizations.requireOrganizationId()));
  }

  /** @param request proveedor conocido u "otro" con su URL
   * @return el proveedor creado, o el que ya tenía esa URL */
  @RequirePermission(value = "llm.catalog.write", legacyRoles = {ADMIN_ROLE})
  @PostMapping
  @ResponseStatus(HttpStatus.CREATED)
  public ProviderItem create(@RequestBody CreateProviderRequest request) {
    UUID actor = HumanPrincipalSupport.requireUser().delegatedUserId();
    if (request == null) {
      throw CatalogCodes.unprocessable("known_id, o label y base_url, son obligatorios.", "known_id",
          CatalogCodes.VALIDATION_REQUIRED, Map.of());
    }
    UUID organization = organizations.requireOrganizationId();
    var created = service.createProvider(organization, null,
        new ProviderDraft(request.knownId(), request.label(), request.baseUrl()), actor);
    return ProviderItem.from(new OrganizationProvider(created, 0));
  }

  /** @param id proveedor de la organización a dar de baja */
  @RequirePermission(value = "llm.catalog.write", legacyRoles = {ADMIN_ROLE})
  @DeleteMapping("/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void delete(@PathVariable UUID id) {
    HumanPrincipalSupport.requireUser();
    service.removeProvider(organizations.requireOrganizationId(), null, id);
  }
}
