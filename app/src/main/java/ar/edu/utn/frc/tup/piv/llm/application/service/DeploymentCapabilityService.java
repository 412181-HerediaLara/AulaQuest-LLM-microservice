package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.ContextBudgetEstimator;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.DeploymentCapabilityPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.DeploymentCapabilityPort.DeploymentRef;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCatalogPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ModelDescriptor;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/** Certifies deployment context capabilities from the provider model catalog.
 * The provider is the source of truth: a deployment whose catalog entry does not
 * publish a context window stays uncertified instead of receiving an invented
 * limit. The snapshot carries a reproducible checksum, not a cryptographic
 * signature, and the merge preserves keys it does not declare. */
@Service
public class DeploymentCapabilityService {
  /** Version of the snapshot format, not of the model. */
  static final String SNAPSHOT_VERSION = "deployment-capabilities/1";
  /** Prefix that identifies the checksum algorithm. */
  private static final String CHECKSUM_PREFIX = "sha256:";
  /** Snapshot key with the certified context window. */
  static final String CONTEXT_WINDOW_TOKENS = "context_window_tokens";
  /** Snapshot key with the tokenizer that actually counts. */
  static final String TOKENIZER_ID = "tokenizer_id";
  /** Snapshot key with the format version. */
  static final String SNAPSHOT_VERSION_KEY = "snapshot_version";
  /** Snapshot key of the checksum. Conserva el nombre histórico {@code signature}
   * que ya exige el lector; es un sello de integridad reproducible sin clave y
   * sin valor de seguridad. */
  static final String CHECKSUM_KEY = "signature";
  /** Snapshot key with the observation instant. */
  static final String OBSERVED_AT = "observed_at";
  /** Active credential state. */
  private static final String ACTIVE = "ACTIVE";
  /** Separator of the canonical payload signed by the integrity seal. */
  private static final String PAYLOAD_SEPARATOR = "\n";

  /** Credential lookup to build the provider material. */
  private final ProviderCredentialPort credentials;
  /** Secret resolution; the only path to clear-text provider keys. */
  private final ProviderSecretStorePort secrets;
  /** Installed provider adapters. */
  private final ProviderCatalogPort registry;
  /** Tokenizer identification for the certified snapshot. */
  private final ContextBudgetEstimator estimator;
  /** Snapshot persistence boundary. */
  private final DeploymentCapabilityPort capabilities;
  /** Time source for the observation instant. */
  private final Clock clock;

  /** @param credentialsParam credential lookup
   * @param secretsParam secret resolution
   * @param registryParam installed provider adapters
   * @param estimatorParam tokenizer identification
   * @param capabilitiesParam snapshot persistence
   */
  @Autowired
  public DeploymentCapabilityService(
      ProviderCredentialPort credentialsParam,
      ProviderSecretStorePort secretsParam,
      ProviderCatalogPort registryParam,
      ContextBudgetEstimator estimatorParam,
      DeploymentCapabilityPort capabilitiesParam) {
    this(credentialsParam, secretsParam, registryParam, estimatorParam, capabilitiesParam,
        Clock.systemUTC());
  }

  /** @param credentialsParam credential lookup
   * @param secretsParam secret resolution
   * @param registryParam installed provider adapters
   * @param estimatorParam tokenizer identification
   * @param capabilitiesParam snapshot persistence
   * @param clockParam time source
   */
  public DeploymentCapabilityService(
      ProviderCredentialPort credentialsParam,
      ProviderSecretStorePort secretsParam,
      ProviderCatalogPort registryParam,
      ContextBudgetEstimator estimatorParam,
      DeploymentCapabilityPort capabilitiesParam,
      Clock clockParam) {
    this.credentials = credentialsParam;
    this.secrets = secretsParam;
    this.registry = registryParam;
    this.estimator = estimatorParam;
    this.capabilities = capabilitiesParam;
    this.clock = clockParam;
  }

  /** Certifies every deployment of the batch that the provider catalog allows.
   * A failure is reported per deployment so one broken credential cannot abort
   * the rest of the batch.
   * @param deployments candidate deployments returned by the persistence port
   * @return certified, skipped and failed deployments
   */
  public CertificationOutcome certifyAll(List<DeploymentRef> deployments) {
    List<UUID> certified = new ArrayList<>();
    List<UUID> skipped = new ArrayList<>();
    List<Failure> failed = new ArrayList<>();
    Map<UUID, CredentialCatalog> catalogs = new HashMap<>();
    for (DeploymentRef deployment : deployments) {
      try {
        CredentialCatalog catalog = catalogFor(deployment, catalogs);
        if (catalog.failure() != null) {
          failed.add(new Failure(deployment.id(), deployment.providerKey(), deployment.modelId(),
              catalog.failure()));
          continue;
        }
        Long contextWindow = contextWindowOf(deployment, catalog.models());
        if (contextWindow == null) {
          skipped.add(deployment.id());
          continue;
        }
        persist(deployment, contextWindow);
        certified.add(deployment.id());
      } catch (RuntimeException exception) {
        failed.add(new Failure(deployment.id(), deployment.providerKey(), deployment.modelId(),
            exception));
      }
    }
    return new CertificationOutcome(List.copyOf(certified), List.copyOf(skipped),
        List.copyOf(failed));
  }

  private CredentialCatalog catalogFor(DeploymentRef deployment,
      Map<UUID, CredentialCatalog> catalogs) {
    CredentialCatalog cached = catalogs.get(deployment.credentialId());
    if (cached != null) {
      return cached;
    }
    CredentialCatalog loaded;
    try {
      loaded = new CredentialCatalog(discover(deployment), null);
    } catch (RuntimeException failure) {
      loaded = new CredentialCatalog(List.of(), failure);
    }
    catalogs.put(deployment.credentialId(), loaded);
    return loaded;
  }

  private List<ModelDescriptor> discover(DeploymentRef deployment) {
    var credential = credentials.get(deployment.credentialId())
        .filter(value -> ACTIVE.equals(value.state()))
        .orElseThrow(() -> new IllegalStateException(
            "La credencial del deployment no está activa"));
    var material = new ProviderCredentialMaterial(credential.providerKey(),
        credential.configuration(), secrets.resolve(credential.secretHandle()));
    return registry.required(deployment.providerKey()).discoverModels(material);
  }

  private static Long contextWindowOf(DeploymentRef deployment, List<ModelDescriptor> models) {
    Optional<ModelDescriptor> model = models.stream()
        .filter(candidate -> deployment.modelId().equals(candidate.modelId()))
        .findFirst();
    return model.map(descriptor -> descriptor.metadata().get(CONTEXT_WINDOW_TOKENS))
        .filter(Number.class::isInstance)
        .map(Number.class::cast)
        .map(Number::longValue)
        .filter(value -> value > 0)
        .orElse(null);
  }

  private void persist(DeploymentRef deployment, long contextWindow) {
    Instant observedAt = Instant.now(clock);
    String tokenizerId = estimator.tokenizerIdFor(deployment.modelId());
    Map<String, Object> snapshot = new LinkedHashMap<>();
    snapshot.put(CONTEXT_WINDOW_TOKENS, contextWindow);
    snapshot.put(TOKENIZER_ID, tokenizerId);
    snapshot.put(SNAPSHOT_VERSION_KEY, SNAPSHOT_VERSION);
    snapshot.put(CHECKSUM_KEY, checksum(deployment, contextWindow, tokenizerId, observedAt));
    snapshot.put(OBSERVED_AT, observedAt.toString());
    capabilities.mergeSnapshot(deployment.id(), snapshot);
  }

  private static String checksum(DeploymentRef deployment, long contextWindow,
      String tokenizerId, Instant observedAt) {
    String payload = String.join(PAYLOAD_SEPARATOR,
        SNAPSHOT_VERSION,
        deployment.id().toString(),
        deployment.providerKey(),
        deployment.modelId(),
        deployment.modelVersion() == null ? "" : deployment.modelVersion(),
        Long.toString(contextWindow),
        tokenizerId,
        observedAt.toString());
    return CHECKSUM_PREFIX + HexFormat.of().formatHex(sha256(payload));
  }

  private static byte[] sha256(String payload) {
    try {
      return MessageDigest.getInstance("SHA-256").digest(payload.getBytes(StandardCharsets.UTF_8));
    } catch (NoSuchAlgorithmException exception) {
      throw new IllegalStateException("SHA-256 no está disponible", exception);
    }
  }

  /** Outcome of one certification batch.
   * @param certified deployments whose snapshot was written
   * @param skipped deployments the provider catalog does not certify
   * @param failed deployments whose certification failed with an error
   */
  public record CertificationOutcome(List<UUID> certified, List<UUID> skipped,
      List<Failure> failed) {
  }

  /** Certification failure bound to one deployment.
   * @param deploymentId affected deployment
   * @param providerKey provider adapter key
   * @param modelId provider model identifier
   * @param error infrastructure or provider failure
   */
  public record Failure(UUID deploymentId, String providerKey, String modelId,
      RuntimeException error) {
  }

  /** Catalog resolved once per credential within a batch.
   * @param models discovered models, empty when discovery failed
   * @param failure discovery failure, or {@code null} when it succeeded
   */
  private record CredentialCatalog(List<ModelDescriptor> models, RuntimeException failure) {
  }
}
