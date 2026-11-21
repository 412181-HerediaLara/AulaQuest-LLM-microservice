package ar.edu.utn.frc.tup.piv.llm.application.studentkey;

import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokModelPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokModelPort.ByokModel;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ByokProviderPort;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Proveedores de la key del alumno: salen de los modelos de chat que el ADMIN
 * habilitó para BYOK (cualquier adaptador) y su URL es la del despliegue.
 * {@code admitted-providers} vacío admite todos menos {@code gemini}, apagado
 * hasta listarlo (no se confirmó su retención); con valores es una lista
 * permitida de identificadores. También guarda la versión del consentimiento. */
@Component
public class StudentKeyCatalog {
  /** Avisos de configuraciones ambiguas, sin datos de las keys. */
  private static final Logger LOG = LoggerFactory.getLogger(StudentKeyCatalog.class);
  /** URL de OpenAI que fija el servidor; el alumno no la elige. */
  public static final String OPENAI_BASE_URL = "https://api.openai.com/v1";
  /** Nombre público del proveedor de la cuenta de ChatGPT. */
  public static final String CHATGPT_CODEX = ByokProviderId.CHATGPT_CODEX;
  /** URL de inferencia de Codex que fija el servidor. */
  public static final String CHATGPT_CODEX_BASE_URL = "https://chatgpt.com/backend-api/codex";
  /** Origen que el servidor declara en la integración con Codex. */
  public static final String CHATGPT_CODEX_ORIGINATOR = "tpi-llm";
  /** Largo de key que no aplica: la cuenta de ChatGPT no usa API key. */
  private static final int NO_KEY_LENGTH = 0;
  /** Largo mínimo de una key de formato desconocido. */
  private static final int GENERIC_MIN = 8;
  /** Largo máximo de una key de formato desconocido. */
  private static final int GENERIC_MAX = 512;
  /** Largo mínimo de las keys de formato conocido. */
  private static final int KNOWN_MIN = 20;
  /** Largo máximo de las keys de formato conocido. */
  private static final int KNOWN_MAX = 256;
  /** Proveedores que se presentan primero, en este orden. */
  private static final List<String> PRESENTATION = List.of("openai", "gemini", "anthropic");
  /** Prefijos de las keys de los proveedores cuyo formato se conoce, por
   * identificador. Los demás (y Gemini, cuyos formatos cambian) no se validan
   * por prefijo. */
  private static final Map<String, String> KNOWN_PREFIXES = Map.of("openai", "sk-", "anthropic", "sk-ant-",
      "api-groq-com", "gsk_", "openrouter-ai", "sk-or-", "api-deepseek-com", "sk-");

  /** Identificadores permitidos; vacío es el valor por defecto (todos menos Gemini). */
  private final Set<String> allowlist;
  /** Versión del consentimiento que el alumno debe aceptar. */
  private final String currentConsent;
  /** Modelos habilitados por el ADMIN. */
  private final ByokModelPort models;
  /** Si se admiten URLs http y destinos internos: solo desarrollo y tests. */
  private final boolean insecure;
  /** Interruptores de la organización y de cada proveedor. */
  private final StudentKeySettingsService settings;

  /** Proveedores del catálogo sin credencial; sin él (tests) no hay catálogo. */
  private ByokProviderPort catalogProviders;
  /** URL de inferencia de Codex. */
  private String codexBaseUrl = CHATGPT_CODEX_BASE_URL;
  /** Origen declarado para Codex. */
  private String codexOriginator = CHATGPT_CODEX_ORIGINATOR;

  /** @param admittedParam identificadores permitidos, separados por coma
   * @param consentVersionParam versión vigente del consentimiento
   * @param modelsParam modelos habilitados por el ADMIN
   * @param insecureParam {@code true} solo en desarrollo o tests (http)
   * @param settingsParam interruptores de la organización y de cada proveedor */
  public StudentKeyCatalog(
      @Value("${llm.student-keys.admitted-providers:}") String admittedParam,
      @Value("${llm.student-keys.consent-version:byok-v1}") String consentVersionParam,
      ByokModelPort modelsParam,
      @Value("${llm.student-keys.allow-insecure-http:false}") boolean insecureParam,
      StudentKeySettingsService settingsParam) {
    this.allowlist = Arrays.stream(admittedParam == null ? new String[0] : admittedParam.split(","))
        .map(value -> value.trim().toLowerCase(Locale.ROOT)).filter(value -> !value.isEmpty())
        .collect(Collectors.toUnmodifiableSet());
    this.currentConsent = consentVersionParam;
    this.models = modelsParam;
    this.insecure = insecureParam;
    this.settings = settingsParam;
  }

  /** @param catalogProvidersParam proveedores del catálogo sin credencial */
  @Autowired
  public void configureCatalog(ByokProviderPort catalogProvidersParam) {
    this.catalogProviders = catalogProvidersParam;
  }

  /** Configuración de la cuenta de ChatGPT, que fija el servidor.
   * @param baseUrl URL de inferencia de Codex
   * @param originator origen declarado para Codex */
  @Autowired
  public void configureCodex(@Value("${llm.chatgpt-codex.base-url:" + CHATGPT_CODEX_BASE_URL + "}") String baseUrl,
      @Value("${llm.chatgpt-codex.originator:" + CHATGPT_CODEX_ORIGINATOR + "}") String originator) {
    this.codexBaseUrl = baseUrl;
    this.codexOriginator = originator;
  }

  /** @param providerId identificador público de un proveedor
   * @return si la configuración lo permite */
  public boolean allowed(String providerId) {
    if (allowlist.isEmpty()) {
      return !ByokProviderId.GEMINI.equals(providerId) && !CHATGPT_CODEX.equals(providerId);
    }
    return allowlist.contains(providerId);
  }

  /** Un proveedor del catálogo (cualquier alcance) queda admitido aunque no esté
   * en la lista del servidor; esa lista solo limita a los de credenciales.
   * @param organization organización
   * @param providerId identificador público de un proveedor
   * @return si la configuración o el catálogo de la organización lo permiten */
  public boolean allowed(UUID organization, String providerId) {
    return allowed(providerId) || catalogProviders != null && catalogProviders.existsActive(organization, providerId);
  }

  /** @param organization organización del alumno
   * @return los proveedores con al menos un modelo habilitado por el ADMIN y
   *     permitidos por la configuración, ordenados por identificador */
  public List<StudentKeyProvider> admitted(UUID organization) {
    return admitted(organization, List.of());
  }

  /** @param organization organización del alumno
   * @param courses cursos cuyos proveedores de catálogo se suman
   * @return los de {@link #admitted(UUID)} más los proveedores con modelos
   *     marcados cargados por esos cursos */
  public List<StudentKeyProvider> admitted(UUID organization, Collection<UUID> courses) {
    if (!settings.studentKeysOn(organization)) {
      return List.of();
    }
    Map<String, List<ByokModel>> byProvider = new LinkedHashMap<>();
    List<ByokModel> all = new ArrayList<>(models.list(organization));
    courses.forEach(course -> all.addAll(models.listCourse(organization, course)));
    all.stream().filter(ByokModel::marked)
        .filter(model -> settings.providerOn(organization, model.provider()))
        .filter(model -> allowed(model.provider()) || models.isProviderCatalogModel(organization, model.deploymentId())
            && allowed(organization, model.provider()))
        .filter(model -> model.origin().baseUrl() == null
            || StudentEndpointRules.acceptable(model.origin().baseUrl(), insecure))
        .forEach(model -> byProvider.computeIfAbsent(model.provider(), key -> new ArrayList<>()).add(model));
    return byProvider.values().stream().filter(StudentKeyCatalog::unambiguous).map(this::providerOf)
        .sorted(Comparator.comparingInt(StudentKeyCatalog::rank).thenComparing(StudentKeyProvider::id)).toList();
  }

  private static boolean unambiguous(List<ByokModel> group) {
    ByokModel first = group.get(0);
    boolean valid = group.stream().noneMatch(model -> ByokProviderId.reservedForAnother(model.provider(),
        model.origin().providerKey(), model.origin().baseUrl()))
        && group.stream().map(model -> ByokProviderId.destinationHost(model.origin().providerKey(),
            model.origin().baseUrl())).distinct().count() == 1;
    if (!valid) {
      LOG.warn("Proveedor BYOK ambiguo excluido: {}", first.provider());
    }
    return valid;
  }

  /** @return versión vigente del consentimiento */
  public String consentVersion() {
    return currentConsent;
  }

  /** @param organization organización del alumno
   * @param id identificador público del proveedor
   * @return el proveedor, si está admitido en esa organización */
  public Optional<StudentKeyProvider> find(UUID organization, String id) {
    return find(organization, id, List.of());
  }

  /** @param organization organización del alumno
   * @param id identificador público del proveedor
   * @param courses cursos cuyos proveedores de catálogo también cuentan
   * @return el proveedor, si está admitido */
  public Optional<StudentKeyProvider> find(UUID organization, String id, Collection<UUID> courses) {
    String wanted = id == null ? "" : id.trim().toLowerCase(Locale.ROOT);
    return admitted(organization, courses).stream().filter(provider -> provider.id().equals(wanted)).findFirst();
  }

  /** @param organization organización del alumno
   * @param id identificador público del proveedor
   * @return el proveedor admitido
   * @throws ResourceNotFoundException si no está admitido (404) */
  public StudentKeyProvider require(UUID organization, String id) {
    return require(organization, id, List.of());
  }

  /** @param organization organización del alumno
   * @param id identificador público del proveedor
   * @param courses cursos cuyos proveedores de catálogo también cuentan
   * @return el proveedor admitido
   * @throws ResourceNotFoundException si no está admitido (404) */
  public StudentKeyProvider require(UUID organization, String id, Collection<UUID> courses) {
    return find(organization, id, courses).orElseThrow(() -> new ResourceNotFoundException("El proveedor no está disponible"));
  }

  /** @param organization organización del alumno
   * @return los identificadores de los proveedores admitidos */
  public List<String> admittedIds(UUID organization) {
    return admittedIds(organization, List.of());
  }

  /** @param organization organización del alumno
   * @param courses cursos cuyos proveedores de catálogo también cuentan
   * @return los identificadores de los proveedores admitidos */
  public List<String> admittedIds(UUID organization, Collection<UUID> courses) {
    return admitted(organization, courses).stream().map(StudentKeyProvider::id).toList();
  }

  // La cuenta de ChatGPT no tiene key: la URL y el origen los fija el servidor.
  private StudentKeyProvider codexOf(List<ByokModel> group) {
    ByokModel first = group.get(0);
    RetentionClass retention = group.stream().map(model -> model.policy().retentionClass())
        .reduce(RetentionClass::worst).orElse(RetentionClass.UNKNOWN);
    return new StudentKeyProvider(CHATGPT_CODEX, first.origin().providerLabel(), CHATGPT_CODEX,
        Map.of("baseUrl", codexBaseUrl, "originator", codexOriginator), "", NO_KEY_LENGTH, NO_KEY_LENGTH,
        List.of(ByokProviderId.CHATGPT_HOST), retention, ByokModelPort.PROBE_MODELS, null);
  }

  // Un proveedor con todos sus modelos marcados: URL del primer despliegue (por
  // orden estable), retención menos favorable y prueba del primero que pide chat.
  private StudentKeyProvider providerOf(List<ByokModel> group) {
    if (CHATGPT_CODEX.equals(group.get(0).provider())) {
      return codexOf(group);
    }
    ByokModel first = group.get(0);
    String id = first.provider();
    String baseUrl = first.origin().baseUrl();
    RetentionClass retention = group.stream().map(model -> model.policy().retentionClass())
        .reduce(RetentionClass::worst).orElse(RetentionClass.UNKNOWN);
    ByokModel chatProbe = group.stream()
        .filter(model -> ByokModelPort.PROBE_CHAT_1_TOKEN.equals(model.policy().probeMode())).findFirst()
        .orElse(null);
    String prefix = KNOWN_PREFIXES.getOrDefault(id, "");
    boolean known = !prefix.isEmpty();
    Map<String, String> configuration = baseUrl == null ? Map.of() : Map.of("baseUrl", baseUrl);
    String host = baseUrl == null ? defaultHost(id) : ByokProviderId.host(baseUrl);
    return new StudentKeyProvider(id, first.origin().providerLabel(), first.origin().providerKey(), configuration,
        prefix, known ? KNOWN_MIN : GENERIC_MIN, known ? KNOWN_MAX : GENERIC_MAX, List.of(host), retention,
        chatProbe == null ? ByokModelPort.PROBE_MODELS : ByokModelPort.PROBE_CHAT_1_TOKEN,
        chatProbe == null ? null : chatProbe.modelId());
  }

  // Orden de presentación: los tres conocidos primero y el resto por nombre.
  private static int rank(StudentKeyProvider provider) {
    int known = PRESENTATION.indexOf(provider.id());
    return known < 0 ? PRESENTATION.size() : known;
  }

  private static String defaultHost(String id) {
    return switch (id) {
      case ByokProviderId.GEMINI -> "generativelanguage.googleapis.com";
      case ByokProviderId.ANTHROPIC -> "api.anthropic.com";
      default -> RetentionClass.OPENAI_HOST;
    };
  }
}
