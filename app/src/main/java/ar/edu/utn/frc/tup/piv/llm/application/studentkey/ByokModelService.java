package ar.edu.utn.frc.tup.piv.llm.application.studentkey;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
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
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;

/** El ADMIN marca qué modelos del sistema pueden fijar los cursos para la key
 * del alumno. */
@Service
public class ByokModelService {
  /** Estado HTTP de un modelo duplicado en el catálogo. */
  private static final int HTTP_CONFLICT = 409;
  /** Campo de las marcas en los errores de validación. */
  private static final String MODELS_FIELD = "models";
  /** Proveedor del catálogo de Codex. */
  private static final String CODEX = "chatgpt-codex";
  /** Largo máximo del identificador de un modelo. */
  private static final int MAX_MODEL_ID = 160;
  /** Caracteres admitidos en el identificador de un modelo. */
  private static final Pattern MODEL_ID_CHARS = Pattern.compile("[A-Za-z0-9._:-]+");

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

  /** Da de alta un modelo de Codex en el catálogo de la organización.
   * @param provider proveedor del catálogo; solo {@code chatgpt-codex}
   * @param modelId identificador del modelo
   * @return el modelo creado */
  public ByokModel addCatalogModel(String provider, String modelId) {
    String wanted = provider == null ? "" : provider.trim().toLowerCase(java.util.Locale.ROOT);
    if (!CODEX.equals(wanted)) {
      throw invalid("El catálogo solo da de alta modelos de Codex.", "provider");
    }
    String model = modelId == null ? "" : modelId.trim();
    if (model.isEmpty()) {
      throw CatalogCodes.unprocessable("model_id es obligatorio.", "model_id", CatalogCodes.VALIDATION_REQUIRED,
          Map.of());
    }
    if (model.length() > MAX_MODEL_ID) {
      throw CatalogCodes.unprocessable("model_id no puede superar los " + MAX_MODEL_ID + " caracteres.",
          "model_id", CatalogCodes.VALIDATION_TOO_LONG, Map.of("max", MAX_MODEL_ID));
    }
    if (!MODEL_ID_CHARS.matcher(model).matches()) {
      throw CatalogCodes.unprocessable("model_id solo admite letras, números y los signos . _ : -.", "model_id",
          CatalogCodes.VALIDATION_INVALID_FORMAT, Map.of());
    }
    UUID organization = organizations.requireOrganizationId();
    if (models.catalogModelExists(organization, model)) {
      throw conflict("Ya hay un modelo con ese identificador en la organización.");
    }
    return models.addCatalogModel(organization, model);
  }

  /** Da de baja un modelo de Codex del catálogo.
   * @param deploymentId despliegue del catálogo */
  public void removeCatalogModel(UUID deploymentId) {
    UUID organization = organizations.requireOrganizationId();
    if (models.catalogModel(organization, deploymentId).isEmpty()
        || !models.removeCatalogModel(organization, deploymentId)) {
      throw new ResourceNotFoundException("El modelo del catálogo no existe en la organización.");
    }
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

  private static RuntimeException invalid(String detail, String field) {
    return CatalogCodes.unprocessable(detail, field, CatalogCodes.VALIDATION_INVALID_VALUE, Map.of());
  }

  private static RuntimeException conflict(String detail) {
    return CodedException.withStatus(HTTP_CONFLICT, CatalogCodes.CONFLICT, detail);
  }
}
