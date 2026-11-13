package ar.edu.utn.frc.tup.piv.llm.application.studentkey;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokModelPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokModelPort.ByokModel;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokModelPort.Mark;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.time.Clock;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** El ADMIN marca qué modelos del sistema pueden fijar los cursos para la key
 * del alumno. */
@Service
public class ByokModelService {
  /** Campo de las marcas en los errores de validación. */
  private static final String MODELS_FIELD = "models";

  /** Marcas por organización. */
  private final ByokModelPort models;
  /** Proveedores admitidos. */
  private final StudentKeyCatalog catalog;
  /** Organización del pedido. */
  private final OrganizationScopeContext organizations;
  /** Reloj del servicio. */
  private final Clock clock;

  /** @param modelsParam marcas por organización
   * @param catalogParam proveedores admitidos
   * @param organizationsParam organización del pedido
   * @param clockParam reloj */
  public ByokModelService(ByokModelPort modelsParam, StudentKeyCatalog catalogParam,
      OrganizationScopeContext organizationsParam, Clock clockParam) {
    this.models = modelsParam;
    this.catalog = catalogParam;
    this.organizations = organizationsParam;
    this.clock = clockParam;
  }

  /** @return los modelos del sistema de los proveedores del catálogo y su marca */
  public List<ByokModel> list() {
    return models.list(organizations.requireOrganizationId(), catalog.admittedIds());
  }

  /** Reemplaza las marcas; los modelos que no vienen quedan sin marca.
   * @param marks marcas pedidas
   * @param actor ADMIN que las cambia
   * @return la lista completa */
  public List<ByokModel> replace(List<Mark> marks, UUID actor) {
    UUID organization = organizations.requireOrganizationId();
    Set<UUID> ids = new HashSet<>();
    for (Mark mark : marks) {
      if (mark.deploymentId() == null || !ids.add(mark.deploymentId())) {
        throw invalid("Cada modelo se marca una sola vez.");
      }
    }
    if (!models.existing(organization, ids, catalog.admittedIds()).equals(ids)) {
      throw invalid("El modelo no existe, es de otra organización o de un proveedor fuera del catálogo.");
    }
    models.replace(organization, marks, actor, clock.instant());
    return models.list(organization, catalog.admittedIds());
  }

  private static RuntimeException invalid(String detail) {
    return CatalogCodes.unprocessable(detail, MODELS_FIELD, CatalogCodes.VALIDATION_INVALID_VALUE, Map.of());
  }
}
