package ar.edu.utn.frc.tup.piv.llm.application.studentkey;

import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokModelPort.ByokModel;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokProviderPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Proveedores que el ADMIN habilita para las keys de alumnos de la
 * organización. Un proveedor deshabilitado no se ofrece a ningún alumno. */
@Service
public class StudentKeyProvidersService {
  /** Proveedores que se presentan primero, en este orden. */
  private static final List<String> PRESENTATION = List.of("openai", "gemini", "anthropic");
  /** Nombre público de la cuenta de ChatGPT cuando todavía no tiene modelos. */
  private static final String CODEX_LABEL = "ChatGPT (Codex)";

  /** Modelos que el ADMIN habilitó, ya filtrados por la regla de servidor. */
  private final ByokModelService models;
  /** Proveedores admitidos por la regla de servidor. */
  private final StudentKeyCatalog catalog;
  /** Interruptores de la organización. */
  private final StudentKeySettingsService settings;
  /** Organización del pedido. */
  private final OrganizationScopeContext organizations;
  /** Proveedores del catálogo sin credencial, de todos los alcances. */
  private final ByokProviderPort catalogProviders;

  /** @param modelsParam modelos habilitados
   * @param catalogParam proveedores admitidos por el servidor
   * @param settingsParam interruptores de la organización
   * @param organizationsParam organización del pedido
   * @param catalogProvidersParam proveedores del catálogo de todos los alcances */
  public StudentKeyProvidersService(ByokModelService modelsParam, StudentKeyCatalog catalogParam,
      StudentKeySettingsService settingsParam, OrganizationScopeContext organizationsParam,
      ByokProviderPort catalogProvidersParam) {
    this.models = modelsParam;
    this.catalog = catalogParam;
    this.settings = settingsParam;
    this.organizations = organizationsParam;
    this.catalogProviders = catalogProvidersParam;
  }

  /** @return los proveedores con su estado, sus conteos y su interruptor */
  public List<ProviderState> list() {
    UUID organization = organizations.requireOrganizationId();
    Map<String, List<ByokModel>> byProvider = new LinkedHashMap<>();
    models.list().forEach(model -> byProvider.computeIfAbsent(model.provider(), key -> new ArrayList<>()).add(model));
    // Los proveedores de catálogo, de cualquier alcance, también se apagan.
    Map<String, String> catalogLabels = new LinkedHashMap<>();
    catalogProviders.listAllActive(organization)
        .forEach(found -> catalogLabels.putIfAbsent(found.provider(), found.label()));
    catalogLabels.keySet().forEach(id -> byProvider.computeIfAbsent(id, key -> new ArrayList<>()));
    if (catalog.allowed(StudentKeyCatalog.CHATGPT_CODEX) && !byProvider.containsKey(StudentKeyCatalog.CHATGPT_CODEX)) {
      byProvider.put(StudentKeyCatalog.CHATGPT_CODEX, List.of());
    }
    return byProvider.entrySet().stream().map(entry -> state(organization, entry.getKey(), entry.getValue(),
        catalogLabels.get(entry.getKey())))
        .sorted(Comparator.comparingInt((ProviderState provider) -> rank(provider.provider()))
            .thenComparing(ProviderState::provider))
        .toList();
  }

  /** @param provider identificador público del proveedor
   * @param enabled si queda habilitado
   * @param actor ADMIN que lo cambia
   * @return la entrada del proveedor, ya actualizada
   * @throws ResourceNotFoundException si el proveedor no está en la lista */
  public ProviderState set(String provider, boolean enabled, UUID actor) {
    String wanted = provider == null ? "" : provider.trim().toLowerCase(Locale.ROOT);
    ProviderState found = list().stream().filter(candidate -> candidate.provider().equals(wanted)).findFirst()
        .orElseThrow(() -> new ResourceNotFoundException("El proveedor no está disponible"));
    settings.setProvider(organizations.requireOrganizationId(), wanted, enabled, actor);
    return new ProviderState(found.provider(), found.providerLabel(), enabled, found.modelsTotal(),
        found.modelsEnabled());
  }

  private ProviderState state(UUID organization, String provider, List<ByokModel> own, String catalogLabel) {
    String label = !own.isEmpty() ? own.get(0).origin().providerLabel()
        : catalogLabel != null ? catalogLabel : CODEX_LABEL;
    int enabled = (int) own.stream().filter(ByokModel::codeAgentEnabled).count();
    return new ProviderState(provider, label, settings.providerOn(organization, provider), own.size(), enabled);
  }

  private static int rank(String provider) {
    int known = PRESENTATION.indexOf(provider);
    return known < 0 ? PRESENTATION.size() : known;
  }

  // - provider: identificador público del proveedor
  // - providerLabel: nombre para mostrar
  // - enabled: si se ofrece a los alumnos
  // - modelsTotal: modelos de ese proveedor habilitados por el ADMIN
  // - modelsEnabled: los que tienen el Agente de código habilitado
  public record ProviderState(String provider, String providerLabel, boolean enabled, int modelsTotal,
      int modelsEnabled) { }
}
