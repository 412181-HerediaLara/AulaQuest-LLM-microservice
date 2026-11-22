package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuditLoggingPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ContextBudgetEstimator;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.DeploymentCapabilityPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.DeploymentCapabilityPort.DeploymentRef;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCatalogPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort;
import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ModelDescriptor;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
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
  /** Snapshot key with the provenance of the limits. */
  static final String SOURCE_KEY = "source";
  /** Snapshot key with the administrator that declared manual limits. */
  static final String DECLARED_BY_KEY = "declared_by_user_id";
  /** Snapshot key with the justification of manual limits. */
  static final String REASON_KEY = "reason";
  /** Provenance of limits published by the provider catalog. */
  public static final String SOURCE_PROVIDER = "PROVIDER";
  /** Provenance of limits declared by an administrator. */
  public static final String SOURCE_MANUAL = "MANUAL";
  /** Audit action when the provider starts publishing a window over a manual one. */
  static final String AUDIT_REPLACED_BY_PROVIDER = "DEPLOYMENT_LIMITS_REPLACED_BY_PROVIDER";
  /** Audit resource type of a model deployment. */
  static final String AUDIT_RESOURCE_TYPE = "MODEL_DEPLOYMENT";
  /** Service identity of the audit events written without a request. */
  private static final String SYSTEM_SERVICE = "llm-service";
  /** System actor: {@code audit_events.actor_user_id} is NOT NULL. */
  private static final UUID SYSTEM_ACTOR = new UUID(0L, 0L);
  /** Logger of the certification outcomes. */
  private static final Logger LOG = LoggerFactory.getLogger(DeploymentCapabilityService.class);
  /** Serializer of the audit details. */
  private static final ObjectMapper JSON = new ObjectMapper();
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
  /** Audit trail for a provider value that replaces a manual one. */
  private final AuditLoggingPort audit;

  /** @param credentialsParam credential lookup
   * @param secretsParam secret resolution
   * @param registryParam installed provider adapters
   * @param estimatorParam tokenizer identification
   * @param capabilitiesParam snapshot persistence
   * @param auditParam audit trail
   */
  @Autowired
  public DeploymentCapabilityService(
      ProviderCredentialPort credentialsParam,
      ProviderSecretStorePort secretsParam,
      ProviderCatalogPort registryParam,
      ContextBudgetEstimator estimatorParam,
      DeploymentCapabilityPort capabilitiesParam,
      AuditLoggingPort auditParam) {
    this(credentialsParam, secretsParam, registryParam, estimatorParam, capabilitiesParam,
        auditParam, Clock.systemUTC());
  }

  // Test seam: the same collaborators with a fixed clock.
  DeploymentCapabilityService(
      ProviderCredentialPort credentialsParam,
      ProviderSecretStorePort secretsParam,
      ProviderCatalogPort registryParam,
      ContextBudgetEstimator estimatorParam,
      DeploymentCapabilityPort capabilitiesParam,
      AuditLoggingPort auditParam,
      Clock clockParam) {
    this.credentials = credentialsParam;
    this.secrets = secretsParam;
    this.registry = registryParam;
    this.estimator = estimatorParam;
    this.capabilities = capabilitiesParam;
    this.audit = auditParam;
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
    capabilities.mergeSnapshot(deployment.id(),
        snapshot(deployment, contextWindow, tokenizerId, observedAt, SOURCE_PROVIDER));
    if (SOURCE_MANUAL.equals(deployment.limitsSource())) {
      LOG.info("El proveedor publica la ventana: reemplaza los límites manuales"
          + " [deploymentId={},providerKey={},modelId={},contextWindowTokens={}]",
          deployment.id(), deployment.providerKey(), deployment.modelId(), contextWindow);
      audit.record(AUDIT_REPLACED_BY_PROVIDER, AUDIT_RESOURCE_TYPE, deployment.id(),
          new CallerIdentity(SYSTEM_SERVICE, SYSTEM_ACTOR, MDC.get(TraceContext.REQUEST_ID_MDC_KEY),
              MDC.get(TraceContext.TRACEPARENT_MDC_KEY)),
          auditDetails(deployment, contextWindow, tokenizerId));
    }
  }

  private static String auditDetails(DeploymentRef deployment, long contextWindow,
      String tokenizerId) {
    Map<String, Object> details = new LinkedHashMap<>();
    details.put("provider_key", deployment.providerKey());
    details.put("model_id", deployment.modelId());
    details.put(CONTEXT_WINDOW_TOKENS, contextWindow);
    details.put(TOKENIZER_ID, tokenizerId);
    details.put("previous_source", SOURCE_MANUAL);
    details.put(SOURCE_KEY, SOURCE_PROVIDER);
    try {
      return JSON.writeValueAsString(details);
    } catch (JsonProcessingException exception) {
      throw new IllegalStateException("No se pudo serializar el detalle de auditoría", exception);
    }
  }

  // Snapshot both writers store, with the same format and checksum.
  /** @param deployment deployment being certified
   * @param contextWindow certified window in tokens
   * @param tokenizerId tokenizer that counts for the deployment
   * @param observedAt observation instant
   * @param source PROVIDER or MANUAL
   * @return fields to merge into the capabilities */
  static Map<String, Object> snapshot(DeploymentRef deployment, long contextWindow,
      String tokenizerId, Instant observedAt, String source) {
    Map<String, Object> snapshot = new LinkedHashMap<>();
    snapshot.put(CONTEXT_WINDOW_TOKENS, contextWindow);
    snapshot.put(TOKENIZER_ID, tokenizerId);
    snapshot.put(SNAPSHOT_VERSION_KEY, SNAPSHOT_VERSION);
    snapshot.put(CHECKSUM_KEY, checksum(deployment, contextWindow, tokenizerId, observedAt));
    snapshot.put(OBSERVED_AT, observedAt.toString());
    snapshot.put(SOURCE_KEY, source);
    return snapshot;
  }

  /** @param deployment deployment to look up
   * @param models catalog models discovered with the credential
   * @return the published window, or null when it is not published */
  static Long publishedWindow(DeploymentRef deployment, List<ModelDescriptor> models) {
    return contextWindowOf(deployment, models);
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
