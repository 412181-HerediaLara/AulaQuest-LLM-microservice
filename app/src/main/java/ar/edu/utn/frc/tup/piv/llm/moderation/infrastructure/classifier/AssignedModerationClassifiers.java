package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier;

import ar.edu.utn.frc.tup.piv.llm.application.exception.SecretStoreUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelCandidateChainPort.ModelCandidate;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort;
import ar.edu.utn.frc.tup.piv.llm.application.service.policy.FunctionAvailabilityResolver;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext.OrganizationScopeUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.FunctionModelNotAssignedException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModerationClassifierKind;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationClassifierPort;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Clasificadores de la moderación social de cada organización, leídos y
 * releídos dentro de ella: nunca con la key de otra (M3). El principal decide
 * y el respaldo responde si falla. Sin asignación usable rige
 * {@code llm.moderation.classifiers}, sin los pagos con key de plataforma
 * (P1). Solo con el AI Gateway. */
@Component
@Profile("!demo")
@ConditionalOnProperty(prefix = "llm.moderation", name = "via-gateway", havingValue = "true")
public class AssignedModerationClassifiers {

  /** Log sin secretos: solo ids de deployment y de modelo. */
  private static final Logger LOG = LoggerFactory.getLogger(AssignedModerationClassifiers.class);
  /** Estado habilitado de un deployment. */
  private static final String ENABLED = "ENABLED";
  /** Estado activo de una credencial. */
  private static final String ACTIVE = "ACTIVE";
  /** Campo de configuración con la URL base del proveedor. */
  private static final String BASE_URL = "baseUrl";
  /** Secreto con la API key. */
  private static final String API_KEY = "apiKey";
  /** Timeout HTTP por defecto para clasificadores, en ms. */
  private static final int DEFAULT_TIMEOUT_MS = 5000;

  /** Asignación de la función. */
  private final ModelCandidateChainPort chains;
  /** Credenciales de los deployments. */
  private final ProviderCredentialPort credentials;
  /** Almacén de las API keys. */
  private final ProviderSecretStorePort secrets;
  /** Techo HTTP de cada tipo de clasificador, en ms. */
  private final Timeouts timeouts;
  /** Organización de quien modera. */
  private OrganizationScopeContext organizations = new OrganizationScopeContext();
  /** Parámetros del servicio de toxicidad (inyectados después de construir). */
  private ToxicityOnnxConfig onnx = ToxicityOnnxConfig.defaults();
  /** Clasificadores de la última lectura de cada organización; vacío si rige
   * la configuración. La clave vacía es la lectura sin organización. */
  private final Map<Optional<UUID>, Optional<List<ModerationClassifierPort>>> snapshots =
      new ConcurrentHashMap<>();

  /** Constructor compatible para pruebas sin timeout explícito de Jev.
   * @param chainsParam asignación de las funciones
   * @param credentialsParam credenciales de proveedor
   * @param secretsParam almacén de las API keys
   * @param safeguardTimeoutMs techo HTTP del safeguard, en ms
   * @param omniTimeoutMs techo HTTP de omni-moderation, en ms */
  public AssignedModerationClassifiers(
      ModelCandidateChainPort chainsParam,
      ProviderCredentialPort credentialsParam,
      ProviderSecretStorePort secretsParam,
      int safeguardTimeoutMs,
      int omniTimeoutMs) {
    this(chainsParam, credentialsParam, secretsParam, safeguardTimeoutMs, omniTimeoutMs, DEFAULT_TIMEOUT_MS);
  }

  /** @param chainsParam asignación de las funciones
   * @param credentialsParam credenciales de proveedor
   * @param secretsParam almacén de las API keys
   * @param safeguardTimeoutMs techo HTTP del safeguard, en ms
   * @param omniTimeoutMs techo HTTP de omni-moderation, en ms
   * @param jevTimeoutMs techo HTTP de jev, en ms */
  @Autowired
  public AssignedModerationClassifiers(
      ModelCandidateChainPort chainsParam,
      ProviderCredentialPort credentialsParam,
      ProviderSecretStorePort secretsParam,
      @Value("${llm.moderation.classifiers.llama-guard.timeout-ms:5000}") int safeguardTimeoutMs,
      @Value("${llm.moderation.classifiers.omni.timeout-ms:5000}") int omniTimeoutMs,
      @Value("${llm.moderation.classifiers.jev.timeout-ms:5000}") int jevTimeoutMs) {
    this.chains = chainsParam;
    this.credentials = credentialsParam;
    this.secrets = secretsParam;
    this.timeouts = new Timeouts(safeguardTimeoutMs, omniTimeoutMs, jevTimeoutMs);
  }

  /** Organización de quien modera; sin él (fixtures) todo se lee sin
   * organización, en la clave vacía.
   * @param organizationsParam contexto compartido de organización */
  @Autowired
  void setOrganizationScope(OrganizationScopeContext organizationsParam) {
    this.organizations = organizationsParam;
  }

  /** Parámetros del servicio de toxicidad; sin él rigen los de por defecto.
   * @param onnxParam timeout, modo de score, piso y métrica de 401 */
  @Autowired(required = false)
  void setToxicityOnnxConfig(ToxicityOnnxConfig onnxParam) {
    this.onnx = onnxParam;
  }

  /** No pensado para extensión.
   * @return los clasificadores asignados a la organización de quien modera, en
   *     orden de prioridad; vacío si rige la configuración */
  public Optional<List<ModerationClassifierPort>> current() {
    Optional<UUID> organization = organizations.organizationId();
    Optional<List<ModerationClassifierPort>> cached = snapshots.get(organization);
    if (cached != null) {
      return cached;
    }
    try {
      Optional<List<ModerationClassifierPort>> read = read(organization);
      snapshots.put(organization, read);
      return read;
    } catch (RuntimeException unavailable) {
      // Pasajera o inesperada: rige la configuración y el refresco reintenta.
      LOG.warn("No se pudo leer la asignación de la moderación social ({}); rige llm.moderation.classifiers",
          unavailable.getClass().getSimpleName());
      return Optional.empty();
    }
  }

  /** Lee la asignación al arrancar. Un error acá no puede frenar el arranque de
   * todo el servicio: rige la configuración y el refresco reintenta. No pensado
   * para extensión. */
  @EventListener(ApplicationReadyEvent.class)
  public void loadAtStartup() {
    try {
      refresh();
    } catch (RuntimeException unexpected) {
      LOG.warn("No se pudo leer la asignación de la moderación social al arrancar ({}); rige"
          + " llm.moderation.classifiers", unexpected.getClass().getSimpleName());
    }
  }

  /** Relee la asignación de cada organización ya vista, cada una dentro de su
   * organización; si la base o el almacén de keys no responden conserva la
   * anterior. No pensado para extensión. */
  @Scheduled(
      initialDelayString = "${llm.moderation.assignment.refresh-delay-ms:30000}",
      fixedDelayString = "${llm.moderation.assignment.refresh-delay-ms:30000}")
  public void refresh() {
    Set<Optional<UUID>> known = new HashSet<>(snapshots.keySet());
    known.add(Optional.empty());
    for (Optional<UUID> organization : known) {
      try {
        snapshots.put(organization, read(organization));
      } catch (DataAccessException | SecretStoreUnavailableException unavailable) {
        // Una caída pasajera no es "sin asignación": volver a la configuración
        // cambiaría de modelos (y quizás de keys) hasta que vuelva.
        LOG.warn("No se pudo leer la asignación de la moderación social; sigue la anterior");
      }
    }
  }

  private Optional<List<ModerationClassifierPort>> read(Optional<UUID> organization) {
    try (var ignored = organization.map(organizations::bindOrganization).orElse(null)) {
      List<ModelCandidate> assigned = assignedCandidates();
      List<ModerationClassifierPort> built = new ArrayList<>();
      for (ModelCandidate candidate : assigned) {
        build(candidate, organization).ifPresent(built::add);
      }
      if (!assigned.isEmpty() && built.isEmpty()) {
        LOG.warn("Ningún modelo asignado a la moderación social se pudo usar; rige llm.moderation.classifiers");
      }
      return built.isEmpty() ? Optional.empty() : Optional.of(List.copyOf(built));
    }
  }

  private List<ModelCandidate> assignedCandidates() {
    try {
      var chain = chains.loadRuntime(ModelFunction.SOCIAL_MODERATION);
      return FunctionAvailabilityResolver.ORGANIZATION_ONLY.organization(FunctionAvailabilityResolver.chainQuery(
          ModelFunction.SOCIAL_MODERATION, null, () -> chain)).unavailable() ? List.of() : chain.candidates();
    } catch (FunctionModelNotAssignedException | IllegalStateException
        | OrganizationScopeUnavailableException unassigned) {
      return List.of();
    }
  }

  /** @param candidate deployment asignado
   * @param organization organización que modera, o vacía sin organización
   * @return su clasificador, o vacío si no se puede usar (se avisa en el log) */
  private Optional<ModerationClassifierPort> build(ModelCandidate candidate, Optional<UUID> organization) {
    var deployment = candidate.deployment();
    Optional<ModerationClassifierKind> kind = ModerationClassifierKind.of(deployment.modelId());
    if (kind.isEmpty() || !ENABLED.equals(deployment.state())) {
      LOG.warn("Moderación social: se ignora el deployment {} ({}): no es un clasificador habilitado",
          deployment.id(), deployment.modelId());
      return Optional.empty();
    }
    // La base o el almacén de keys caídos no hacen inusable al deployment: esas
    // fallas suben y refresh() conserva la asignación anterior.
    var credential = credentials.get(candidate.credentialId()).filter(c -> ACTIVE.equals(c.state()));
    if (credential.isEmpty()) {
      LOG.warn("Moderación social: se ignora el deployment {} ({}): su credencial no está activa",
          deployment.id(), deployment.modelId());
      return Optional.empty();
    }
    // M3: la moderación no pasa por ProviderInvocationGateway, así que el
    // control va acá: una key de otra organización se descarta como inusable.
    if (organization.isPresent() && !"USER".equals(credential.get().scopeName())
        && !organization.get().equals(credential.get().organizationId())) {
      LOG.warn("Moderación social: se ignora el deployment {} ({}): su key es de otra organización",
          deployment.id(), deployment.modelId());
      return Optional.empty();
    }
    try {
      // Una key que ya no está en el Vault (o ilegible) inutiliza solo este
      // deployment.
      String apiKey = secrets.resolve(credential.get().secretHandle()).get(API_KEY);
      String baseUrl = classifierBaseUrl(credential.get().configuration().get(BASE_URL));
      var binding = new ar.edu.utn.frc.tup.piv.llm.application.port.out.EconomicLedgerPort.CredentialAttribution(
          credential.get().id(), credential.get().scopeName());
      var target = new ar.edu.utn.frc.tup.piv.llm.application.port.out.EconomicLedgerPort.Target(
          deployment.provider(), deployment.modelId(), deployment.id(), binding);
      return Optional.of(new AssignedClassifier(
          classifier(kind.get(), baseUrl, apiKey, deployment.modelId()), target));
    } catch (IllegalStateException | IllegalArgumentException unusable) {
      LOG.warn("Moderación social: no se pudo preparar el deployment {} ({}): {}",
          deployment.id(), deployment.modelId(), unusable.getClass().getSimpleName());
      return Optional.empty();
    }
  }

  private MeteredClassifier classifier(
      ModerationClassifierKind kind, String baseUrl, String apiKey, String model) {
    return switch (kind) {
      case SAFEGUARD -> new GroqSafeguardAdapter(baseUrl, apiKey, model, timeouts.safeguardMs());
      case OPENAI_MODERATION -> {
        if (apiKey == null || apiKey.isBlank()) {
          throw new IllegalStateException("sin API key");
        }
        yield new OpenAiModerationAdapter(baseUrl, apiKey, model, timeouts.omniMs());
      }
      case JEV -> {
        if (apiKey == null || apiKey.isBlank()) {
          throw new IllegalStateException("sin API key");
        }
        yield new JevModerationAdapter(baseUrl, apiKey, model, timeouts.jevMs());
      }
      case ONNX_TOXICITY ->
          new ToxicityOnnxAdapter(baseUrl, apiKey, model, onnx);
    };
  }

  /** Las credenciales guardan la URL de la API compatible con OpenAI
   * ({@code https://api.groq.com/openai/v1}); los clasificadores agregan su
   * propio {@code /v1/...}.
   * @param baseUrl URL base de la credencial
   * @return la URL sin la barra final ni el {@code /v1}
   * @throws IllegalStateException si la credencial no tiene URL */
  static String classifierBaseUrl(String baseUrl) {
    if (baseUrl == null || baseUrl.isBlank()) {
      throw new IllegalStateException("credencial sin baseUrl");
    }
    String trimmed = baseUrl.trim().replaceFirst("/+$", "");
    return trimmed.endsWith("/v1") ? trimmed.substring(0, trimmed.length() - "/v1".length()) : trimmed;
  }

  /** @param safeguardMs techo HTTP del safeguard, en ms
   * @param omniMs techo HTTP de omni-moderation, en ms
   * @param jevMs techo HTTP de jev, en ms */
  private record Timeouts(int safeguardMs, int omniMs, int jevMs) { }
}
