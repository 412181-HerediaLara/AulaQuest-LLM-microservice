package ar.edu.utn.frc.tup.piv.llm.application.studentkey;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokModelPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokModelPort.ByokModel;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokModelPort.Mark;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.time.Clock;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;

/** El ADMIN marca qué modelos del sistema pueden fijar los cursos para la key
 * del alumno, de cualquier adaptador admitido, y declara de cada uno cómo
 * retiene el proveedor lo que recibe y si lo acepta para ASISTIDO y AGENTE. */
@Service
public class ByokModelService {
  /** Estado HTTP de un modelo duplicado en el catálogo. */
  private static final int HTTP_CONFLICT = 409;
  /** Código del error de una marca del tutor socrático. */
  public static final String TUTOR_NOT_ALLOWED = "BYOK_TUTOR_NOT_ALLOWED";
  /** Campo de las marcas en los errores de validación. */
  private static final String MODELS_FIELD = "models";
  /** Proveedor del catálogo de Codex. */
  private static final String CODEX = "chatgpt-codex";
  /** Largo máximo del identificador de un modelo. */
  private static final int MAX_MODEL_ID = 160;
  /** Id admitido: letra o número al inicio y {@code /} entre tramos. */
  private static final Pattern MODEL_ID_CHARS = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._:-]*(/[A-Za-z0-9._:-]+)*");

  /** Marcas por organización. */
  private final ByokModelPort models;
  /** Proveedores admitidos. */
  private final StudentKeyCatalog catalog;
  /** Organización del pedido. */
  private final OrganizationScopeContext organizations;
  /** Reloj del servicio. */
  private final Clock clock;
  /** Interruptor de las keys de alumnos de la organización. */
  private final StudentKeySettingsService settings;

  /** @param modelsParam marcas por organización
   * @param catalogParam proveedores admitidos
   * @param organizationsParam organización del pedido
   * @param clockParam reloj
   * @param settingsParam interruptor de las keys de alumnos */
  public ByokModelService(ByokModelPort modelsParam, StudentKeyCatalog catalogParam,
      OrganizationScopeContext organizationsParam, Clock clockParam,
      StudentKeySettingsService settingsParam) {
    this.models = modelsParam;
    this.catalog = catalogParam;
    this.organizations = organizationsParam;
    this.clock = clockParam;
    this.settings = settingsParam;
  }

  /** @return los modelos de chat del sistema que la configuración permite,
   *     con su marca, su retención y su aceptación */
  public List<ByokModel> list() {
    return allowed(organizations.requireOrganizationId());
  }

  /** Da de alta un modelo de Codex en el catálogo de la organización.
   * @param provider proveedor del catálogo; solo {@code chatgpt-codex}
   * @param modelId identificador del modelo
   * @return el modelo creado */
  public ByokModel addCatalogModel(String provider, String modelId) {
    settings.requireUnlocked(organizations.requireOrganizationId());
    String wanted = provider == null ? "" : provider.trim().toLowerCase(java.util.Locale.ROOT);
    if (!CODEX.equals(wanted)) {
      throw invalid("El catálogo solo da de alta modelos de Codex.", "provider");
    }
    String model = requireModelId(modelId);
    UUID organization = organizations.requireOrganizationId();
    if (models.catalogModelExists(organization, model)) {
      throw conflict("Ya hay un modelo con ese identificador en la organización.");
    }
    return models.addCatalogModel(organization, model);
  }

  /** @param modelId identificador recibido
   * @return el identificador sin espacios
   * @throws CodedException 422 si falta, es largo o tiene caracteres no admitidos */
  static String requireModelId(String modelId) {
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
      throw CatalogCodes.unprocessable("model_id solo admite letras, números y . _ : - /, sin / al empezar, al final ni repetida.",
          "model_id", CatalogCodes.VALIDATION_INVALID_FORMAT, Map.of());
    }
    return model;
  }

  /** Da de baja un modelo de Codex del catálogo.
   * @param deploymentId despliegue del catálogo */
  public void removeCatalogModel(UUID deploymentId) {
    UUID organization = organizations.requireOrganizationId();
    settings.requireUnlocked(organization);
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
    settings.requireUnlocked(organization);
    if (marks.stream().anyMatch(Mark::tutorEnabled)) {
      throw CatalogCodes.unprocessable("El tutor socrático no usa keys de alumnos.", MODELS_FIELD, TUTOR_NOT_ALLOWED,
          Map.of());
    }
    Set<UUID> ids = new HashSet<>();
    for (Mark mark : marks) {
      if (mark.deploymentId() == null || !ids.add(mark.deploymentId())) {
        throw invalid("Cada modelo se marca una sola vez.");
      }
      requireProbeMode(mark.probeMode());
    }
    Map<UUID, ByokModel> current = new HashMap<>();
    allowed(organization).forEach(model -> current.put(model.deploymentId(), model));
    if (!current.keySet().containsAll(ids)) {
      throw invalid("El modelo no existe, es de otra organización o de un proveedor que la configuración no admite.");
    }
    List<Mark> completed = marks.stream().map(mark -> complete(mark, current.get(mark.deploymentId()))).toList();
    validateDestinations(completed, current);
    // La base solo guarda la aceptación junto a una función encendida: una aceptación
    // nueva sin función se perdería en silencio.
    for (Mark mark : marks) {
      boolean lost = Boolean.TRUE.equals(mark.acceptedForAssistedLevels()) && !mark.tutorEnabled()
          && !mark.codeAgentEnabled() && !current.get(mark.deploymentId()).policy().acceptedForAssistedLevels();
      if (lost) {
        throw CatalogCodes.unprocessable("La aceptación de la retención se guarda junto con el modelo habilitado.",
            MODELS_FIELD, CatalogCodes.VALIDATION_INVALID_VALUE, Map.of("deployment_id", mark.deploymentId()));
      }
    }
    models.replace(organization, completed, actor, clock.instant());
    return allowed(organization);
  }

  // Lo que el pedido no trae se conserva: la retención y el modo de prueba
  // actuales (o la retención derivada del host si el modelo no tenía marca) y la
  // aceptación vigente.
  private static Mark complete(Mark mark, ByokModel current) {
    RetentionClass retention = mark.retentionClass() != null ? mark.retentionClass()
        : current.policy().retentionClass();
    String probe = mark.probeMode() != null ? mark.probeMode() : current.policy().probeMode();
    boolean accepted = mark.acceptedForAssistedLevels() != null ? mark.acceptedForAssistedLevels()
        : current.policy().acceptedForAssistedLevels();
    return new Mark(mark.deploymentId(), mark.tutorEnabled(), mark.codeAgentEnabled(), retention, accepted, probe);
  }

  private static void validateDestinations(List<Mark> marks, Map<UUID, ByokModel> current) {
    Map<String, String> hosts = new HashMap<>();
    for (Mark mark : marks) {
      ByokModel model = current.get(mark.deploymentId());
      String protocol = model.origin().providerKey();
      String url = model.origin().baseUrl();
      String host = ByokProviderId.destinationHost(protocol, url);
      boolean noStoreHost = RetentionClass.OPENAI_HOST.equals(host) || CODEX.equals(protocol);
      if (mark.retentionClass() == RetentionClass.FORCED_NO_STORE && !noStoreHost) {
        throw CatalogCodes.unprocessable("FORCED_NO_STORE solo se admite para OpenAI y la cuenta de ChatGPT.", "retention_class",
            CatalogCodes.VALIDATION_INVALID_VALUE, Map.of("deployment_id", mark.deploymentId()));
      }
      if (mark.tutorEnabled() || mark.codeAgentEnabled()) {
        String previous = hosts.putIfAbsent(model.provider(), host);
        if (ByokProviderId.reservedForAnother(model.provider(), protocol, url)
            || (previous != null && !previous.equals(host))) {
          throw CatalogCodes.unprocessable("El identificador del proveedor corresponde a otro destino.", MODELS_FIELD,
              CatalogCodes.VALIDATION_INVALID_VALUE, Map.of("deployment_id", mark.deploymentId()));
        }
      }
    }
  }

  private List<ByokModel> allowed(UUID organization) {
    return models.list(organization).stream().filter(model -> catalog.allowed(organization, model.provider())).toList();
  }

  private static void requireProbeMode(String probeMode) {
    boolean valid = probeMode == null || ByokModelPort.PROBE_MODELS.equals(probeMode)
        || ByokModelPort.PROBE_CHAT_1_TOKEN.equals(probeMode);
    if (!valid) {
      throw CatalogCodes.unprocessable("probe_mode debe ser MODELS o CHAT_1_TOKEN.", "probe_mode",
          CatalogCodes.VALIDATION_INVALID_VALUE, Map.of());
    }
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
