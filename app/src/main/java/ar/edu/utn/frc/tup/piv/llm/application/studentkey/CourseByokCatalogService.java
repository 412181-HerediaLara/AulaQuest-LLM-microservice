package ar.edu.utn.frc.tup.piv.llm.application.studentkey;

import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokModelPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokModelPort.ByokModel;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokProviderPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokProviderPort.CatalogProvider;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.StudentKeySettingsPort;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.ByokProviderService.KnownProvider;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.ByokProviderService.ProviderDraft;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Catálogo BYOK del curso: las reglas y el interruptor de profesores son de
 * {@link ByokProviderService}; acá solo se verifica que cada baja sea del curso. */
@Service
public class CourseByokCatalogService {
  /** Proveedores y modelos de catálogo. */
  private final ByokProviderService catalog;
  /** Proveedores vigentes. */
  private final ByokProviderPort providers;
  /** Modelos de catálogo. */
  private final ByokModelPort models;
  /** Interruptor de la organización para que los profesores agreguen. */
  private final StudentKeySettingsPort settings;
  /** Organización del pedido. */
  private final OrganizationScopeContext organizations;

  /** @param catalogParam reglas de alta y baja del catálogo
   * @param providersParam proveedores del catálogo
   * @param modelsParam modelos del catálogo
   * @param settingsParam interruptor de la organización
   * @param organizationsParam organización del pedido */
  public CourseByokCatalogService(ByokProviderService catalogParam, ByokProviderPort providersParam,
      ByokModelPort modelsParam, StudentKeySettingsPort settingsParam, OrganizationScopeContext organizationsParam) {
    this.catalog = catalogParam;
    this.providers = providersParam;
    this.models = modelsParam;
    this.settings = settingsParam;
    this.organizations = organizationsParam;
  }

  /** @param course curso
   * @return lo que el curso ve del catálogo: el interruptor, la lista fija, los
   *     proveedores de la organización y del curso y los modelos del curso */
  public View view(UUID course) {
    UUID organization = organizations.requireOrganizationId();
    return new View(settings.teachersCanAdd(organization), catalog.known(),
        providers.listForCourse(organization, course), models.listCourse(organization, course));
  }

  /** @param course curso
   * @param draft proveedor pedido
   * @param actor profesor
   * @return el proveedor; si es de la organización, ya existía con esa URL */
  public CatalogProvider addProvider(UUID course, ProviderDraft draft, UUID actor) {
    UUID organization = organizations.requireOrganizationId();
    return catalog.createProvider(organization, course, draft, actor);
  }

  /** @param course curso
   * @param id proveedor del curso; uno de la organización responde 404 */
  public void removeProvider(UUID course, UUID id) {
    UUID organization = organizations.requireOrganizationId();
    boolean own = providers.find(organization, id).filter(found -> course.equals(found.courseCohortId())).isPresent();
    if (!own) {
      throw new ResourceNotFoundException("El proveedor no existe en el curso.");
    }
    catalog.removeProvider(organization, course, id);
  }

  /** @param course curso
   * @param provider proveedor del catálogo de la organización o del curso
   * @param modelId modelo del proveedor
   * @param acceptRetention si el profesor acepta la retención del proveedor
   * @param actor profesor
   * @return el modelo creado */
  public ByokModel addModel(UUID course, String provider, String modelId, boolean acceptRetention, UUID actor) {
    UUID organization = organizations.requireOrganizationId();
    return catalog.addModel(organization, course, new ByokProviderService.NewModel(provider, modelId, acceptRetention),
        actor);
  }

  /** @param course curso
   * @param deploymentId modelo del curso; de otro curso responde 404 */
  public void removeModel(UUID course, UUID deploymentId) {
    UUID organization = organizations.requireOrganizationId();
    if (models.listCourse(organization, course).stream().noneMatch(model -> deploymentId.equals(model.deploymentId()))) {
      throw new ResourceNotFoundException("El modelo no existe en el curso.");
    }
    catalog.removeModel(organization, course, deploymentId);
  }

  // Lo que ve el curso.
  // - teachersCanAdd: interruptor de la organización
  // - known: lista fija de proveedores conocidos
  // - providers: los de la organización y los del curso
  // - models: los modelos cargados por el curso
  public record View(boolean teachersCanAdd, List<KnownProvider> known, List<CatalogProvider> providers,
      List<ByokModel> models) { }
}
