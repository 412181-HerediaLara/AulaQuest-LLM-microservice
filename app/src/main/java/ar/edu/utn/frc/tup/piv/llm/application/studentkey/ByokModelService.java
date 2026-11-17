package ar.edu.utn.frc.tup.piv.llm.application.studentkey;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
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
import org.springframework.stereotype.Service;

/** El ADMIN marca qué modelos del sistema pueden fijar los cursos para la key
 * del alumno, de cualquier adaptador admitido, y declara de cada uno cómo
 * retiene el proveedor lo que recibe y si lo acepta para ASISTIDO y AGENTE. */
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

  /** @return los modelos de chat del sistema que la configuración permite,
   *     con su marca, su retención y su aceptación */
  public List<ByokModel> list() {
    return allowed(organizations.requireOrganizationId());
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
      requireProbeMode(mark.probeMode());
    }
    Map<UUID, ByokModel> current = new HashMap<>();
    allowed(organization).forEach(model -> current.put(model.deploymentId(), model));
    if (!current.keySet().containsAll(ids)) {
      throw invalid("El modelo no existe, es de otra organización o de un proveedor que la configuración no admite.");
    }
    List<Mark> completed = marks.stream().map(mark -> complete(mark, current.get(mark.deploymentId()))).toList();
    validateDestinations(completed, current);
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
      if (mark.retentionClass() == RetentionClass.FORCED_NO_STORE && !RetentionClass.OPENAI_HOST.equals(host)) {
        throw CatalogCodes.unprocessable("FORCED_NO_STORE solo se admite para OpenAI.", "retention_class",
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
    return models.list(organization).stream().filter(model -> catalog.allowed(model.provider())).toList();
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
}
