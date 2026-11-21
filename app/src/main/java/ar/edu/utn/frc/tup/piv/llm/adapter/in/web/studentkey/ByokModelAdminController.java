package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.studentkey;

import static ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.LegacyRoles.ADMIN_ROLE;

import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.HumanPrincipalSupport;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.studentkey.StudentKeyDtos.ByokMarkRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.studentkey.StudentKeyDtos.ByokModelItem;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.studentkey.StudentKeyDtos.ByokModelsRequest;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.studentkey.StudentKeyDtos.ByokModelsResponse;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.studentkey.StudentKeyDtos.CatalogModelRequest;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokModelPort.Mark;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.ByokModelService;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.ByokProviderId;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.ByokProviderService;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.ByokProviderService.NewModel;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** El ADMIN marca los modelos del sistema que los cursos pueden fijar para la
 * key del alumno y administra el catálogo de Codex. */
@RestController
@RequestMapping("${app.api.private-path}/admin/byok-models")
public class ByokModelAdminController {
  /** Casos de uso de las marcas y del catálogo. */
  private final ByokModelService service;
  /** Alta de modelos de proveedores del catálogo. */
  private final ByokProviderService providers;
  /** Organización del pedido. */
  private final OrganizationScopeContext organizations;

  /** @param serviceParam casos de uso de las marcas y del catálogo
   * @param providersParam alta de modelos de proveedores del catálogo
   * @param organizationsParam organización del pedido */
  public ByokModelAdminController(ByokModelService serviceParam, ByokProviderService providersParam,
      OrganizationScopeContext organizationsParam) {
    this.service = serviceParam;
    this.providers = providersParam;
    this.organizations = organizationsParam;
  }

  /** @return los modelos del sistema de los proveedores del catálogo y sus dos marcas */
  @RequirePermission(value = "llm.catalog.read", legacyRoles = {ADMIN_ROLE})
  @GetMapping
  public ByokModelsResponse list() {
    HumanPrincipalSupport.requireUser();
    return ByokModelsResponse.from(service.list());
  }

  /** @param request marcas a dejar; los modelos que no vienen quedan sin marca
   * @return la lista completa, como el GET */
  @RequirePermission(value = "llm.catalog.write", legacyRoles = {ADMIN_ROLE})
  @PutMapping
  public ByokModelsResponse replace(@RequestBody ByokModelsRequest request) {
    if (request == null || request.models() == null) {
      throw CatalogCodes.unprocessable("models es obligatorio.", "models", CatalogCodes.VALIDATION_REQUIRED,
          Map.of());
    }
    UUID actor = HumanPrincipalSupport.requireUser().delegatedUserId();
    List<Mark> marks = request.models().stream().map(ByokMarkRequest::toMark).toList();
    return ByokModelsResponse.from(service.replace(marks, actor));
  }

  /** @param request proveedor y modelo a dar de alta en el catálogo
   * @return el modelo creado */
  @RequirePermission(value = "llm.catalog.write", legacyRoles = {ADMIN_ROLE})
  @PostMapping("/catalog")
  @ResponseStatus(HttpStatus.CREATED)
  public ByokModelItem createCatalogModel(@RequestBody CatalogModelRequest request) {
    UUID actor = HumanPrincipalSupport.requireUser().delegatedUserId();
    if (request == null) {
      throw CatalogCodes.unprocessable("provider y model_id son obligatorios.", "provider",
          CatalogCodes.VALIDATION_REQUIRED, Map.of());
    }
    boolean codex = request.provider() != null && ByokProviderId.CHATGPT_CODEX.equals(request.provider().trim());
    if (codex) {
      return ByokModelItem.from(service.addCatalogModel(request.provider(), request.modelId()));
    }
    var wanted = new NewModel(request.provider(), request.modelId(), Boolean.TRUE.equals(request.acceptRetention()));
    return ByokModelItem.from(providers.addModel(organizations.requireOrganizationId(), null, wanted, actor));
  }

  /** @param deploymentId despliegue del catálogo a dar de baja */
  @RequirePermission(value = "llm.catalog.write", legacyRoles = {ADMIN_ROLE})
  @DeleteMapping("/catalog/{deploymentId}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void deleteCatalogModel(@PathVariable UUID deploymentId) {
    HumanPrincipalSupport.requireUser();
    service.removeCatalogModel(deploymentId);
  }
}
