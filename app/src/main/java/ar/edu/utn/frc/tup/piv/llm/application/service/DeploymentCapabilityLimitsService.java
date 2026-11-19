package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CalibrationConflictException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AuditLoggingPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ContextBudgetEstimator;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.DeploymentCapabilityPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.DeploymentCapabilityPort.DeploymentRef;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.DeploymentCapabilityPort.StoredDeployment;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCatalogPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderSecretStorePort;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderCredentialMaterial;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/** Audited manual declaration of a deployment's limits when its provider
 * does not publish the window. Same snapshot, writer and checksum as the
 * refresh worker plus the provenance (MANUAL, who, why). A value that the
 * provider publishes is never overwritten. */
@Service
public class DeploymentCapabilityLimitsService {
  /** Smallest window an administrator may declare (the reader rejects less). */
  public static final long MIN_CONTEXT_WINDOW_TOKENS = 1024L;
  /** Largest window an administrator may declare. */
  public static final long MAX_CONTEXT_WINDOW_TOKENS = 10_000_000L;
  /** Shortest accepted justification. */
  public static final int MIN_REASON_LENGTH = 10;
  /** Longest accepted justification. */
  public static final int MAX_REASON_LENGTH = 500;
  /** Conflict code: the provider already publishes the window. */
  public static final String PROVIDER_LIMITS_PUBLISHED = "PROVIDER_LIMITS_PUBLISHED";
  /** Audit action of a manual declaration. */
  static final String AUDIT_DECLARED = "DEPLOYMENT_LIMITS_DECLARED";
  /** Audit action of the removal of a manual declaration. */
  static final String AUDIT_CLEARED = "DEPLOYMENT_LIMITS_CLEARED";
  /** Not-found message; a foreign deployment answers like a missing one. */
  private static final String NOT_FOUND = "El modelo no existe";
  /** Active credential state. */
  private static final String ACTIVE = "ACTIVE";
  /** Lifecycle log. */
  private static final Logger LOG = LoggerFactory.getLogger(DeploymentCapabilityLimitsService.class);
  /** Serializer of the audit details. */
  private static final ObjectMapper JSON = new ObjectMapper();

  /** Credential lookup and organization scope. */
  private final ProviderCredentialPort credentials;
  /** Secret resolution, to ask the catalog whether the provider publishes the window. */
  private final ProviderSecretStorePort secrets;
  /** Installed provider adapters. */
  private final ProviderCatalogPort registry;
  /** Supported tokenizers. */
  private final ContextBudgetEstimator estimator;
  /** Snapshot persistence, shared with the refresh worker. */
  private final DeploymentCapabilityPort capabilities;
  /** Audit trail. */
  private final AuditLoggingPort audit;
  /** Time source for the observation instant. */
  private final Clock clock;

  /** @param credentialsParam credential lookup and organization scope
   * @param secretsParam secret resolution
   * @param registryParam installed provider adapters
   * @param estimatorParam supported tokenizers
   * @param capabilitiesParam snapshot persistence
   * @param auditParam audit trail */
  @Autowired
  public DeploymentCapabilityLimitsService(
      ProviderCredentialPort credentialsParam, ProviderSecretStorePort secretsParam,
      ProviderCatalogPort registryParam, ContextBudgetEstimator estimatorParam,
      DeploymentCapabilityPort capabilitiesParam, AuditLoggingPort auditParam) {
    this(credentialsParam, secretsParam, registryParam, estimatorParam, capabilitiesParam,
        auditParam, Clock.systemUTC());
  }

  // Test seam: the same collaborators with a fixed clock.
  DeploymentCapabilityLimitsService(
      ProviderCredentialPort credentialsParam, ProviderSecretStorePort secretsParam,
      ProviderCatalogPort registryParam, ContextBudgetEstimator estimatorParam,
      DeploymentCapabilityPort capabilitiesParam, AuditLoggingPort auditParam, Clock clockParam) {
    this.credentials = credentialsParam;
    this.secrets = secretsParam;
    this.registry = registryParam;
    this.estimator = estimatorParam;
    this.capabilities = capabilitiesParam;
    this.audit = auditParam;
    this.clock = clockParam;
  }

  /** Declares (or updates) the manual limits of a deployment.
   * @param credentialId credential that owns the deployment
   * @param deploymentId deployment to certify manually
   * @param declaration window, tokenizer and justification
   * @param actor administrator that declares them
   * @return the snapshot now stored */
  public LimitsSnapshot declare(UUID credentialId, UUID deploymentId, Declaration declaration,
      CallerIdentity actor) {
    String reason = validated(declaration);
    StoredDeployment stored = requireOwn(credentialId, deploymentId);
    DeploymentRef deployment = stored.ref();
    if (providerCertified(stored) || providerPublishes(deployment)) {
      throw new CalibrationConflictException(PROVIDER_LIMITS_PUBLISHED,
          "El proveedor ya publica la ventana de contexto de este modelo: no se puede"
              + " reemplazar un dato certificado por el proveedor.");
    }
    Instant observedAt = Instant.now(clock);
    Map<String, Object> snapshot = DeploymentCapabilityService.snapshot(deployment,
        declaration.contextWindowTokens(), declaration.tokenizerId(), observedAt,
        DeploymentCapabilityService.SOURCE_MANUAL);
    snapshot.put(DeploymentCapabilityService.DECLARED_BY_KEY, actor.delegatedUserId().toString());
    snapshot.put(DeploymentCapabilityService.REASON_KEY, reason);
    capabilities.mergeSnapshot(deploymentId, snapshot);
    audit.record(AUDIT_DECLARED, DeploymentCapabilityService.AUDIT_RESOURCE_TYPE, deploymentId,
        actor, details(deployment, snapshot));
    LOG.info("Límites manuales declarados [deploymentId={},providerKey={},modelId={},"
        + "contextWindowTokens={},actor={}]", deploymentId, deployment.providerKey(),
        deployment.modelId(), declaration.contextWindowTokens(), actor.delegatedUserId());
    return snapshotOf(snapshot);
  }

  /** Returns a manually certified deployment to the uncertified state.
   * @param credentialId credential that owns the deployment
   * @param deploymentId deployment to clear
   * @param actor administrator that removes the declaration */
  public void clear(UUID credentialId, UUID deploymentId, CallerIdentity actor) {
    StoredDeployment stored = requireOwn(credentialId, deploymentId);
    if (!stored.capabilities().containsKey(DeploymentCapabilityService.CONTEXT_WINDOW_TOKENS)) {
      return;
    }
    if (!DeploymentCapabilityService.SOURCE_MANUAL.equals(
        stored.capabilities().get(DeploymentCapabilityService.SOURCE_KEY))) {
      throw new CalibrationConflictException(PROVIDER_LIMITS_PUBLISHED,
          "Los límites de este modelo los certificó el proveedor: no se pueden quitar.");
    }
    capabilities.clearSnapshot(deploymentId);
    audit.record(AUDIT_CLEARED, DeploymentCapabilityService.AUDIT_RESOURCE_TYPE, deploymentId,
        actor, details(stored.ref(), stored.capabilities()));
    LOG.info("Límites manuales quitados [deploymentId={},providerKey={},modelId={},actor={}]",
        deploymentId, stored.ref().providerKey(), stored.ref().modelId(), actor.delegatedUserId());
  }

  private String validated(Declaration declaration) {
    long window = declaration.contextWindowTokens();
    if (window < MIN_CONTEXT_WINDOW_TOKENS || window > MAX_CONTEXT_WINDOW_TOKENS) {
      throw new CodedException(CatalogCodes.VALIDATION_OUT_OF_RANGE,
          "context_window_tokens debe estar entre " + MIN_CONTEXT_WINDOW_TOKENS + " y "
              + MAX_CONTEXT_WINDOW_TOKENS);
    }
    if (declaration.tokenizerId() == null
        || !estimator.supportedTokenizerIds().contains(declaration.tokenizerId())) {
      throw new CodedException(CatalogCodes.VALIDATION_INVALID_VALUE,
          "tokenizer_id no es uno de los soportados: "
              + String.join(", ", estimator.supportedTokenizerIds().stream().sorted().toList()));
    }
    String reason = declaration.reason() == null ? "" : declaration.reason().trim();
    if (reason.length() < MIN_REASON_LENGTH || reason.length() > MAX_REASON_LENGTH) {
      throw new CodedException(CatalogCodes.VALIDATION_INVALID_VALUE,
          "reason debe tener entre " + MIN_REASON_LENGTH + " y " + MAX_REASON_LENGTH
              + " caracteres");
    }
    return reason;
  }

  private StoredDeployment requireOwn(UUID credentialId, UUID deploymentId) {
    if (!credentials.inRequestOrganization(credentialId)) {
      throw new ResourceNotFoundException(NOT_FOUND);
    }
    return capabilities.find(credentialId, deploymentId)
        .orElseThrow(() -> new ResourceNotFoundException(NOT_FOUND));
  }

  // Ventana sin origen MANUAL: la escribió el worker desde el catálogo.
  private static boolean providerCertified(StoredDeployment stored) {
    Map<String, Object> current = stored.capabilities();
    return current.get(DeploymentCapabilityService.CONTEXT_WINDOW_TOKENS) instanceof Number
        && !DeploymentCapabilityService.SOURCE_MANUAL.equals(
            current.get(DeploymentCapabilityService.SOURCE_KEY));
  }

  // Si el catálogo no responde se sigue: el worker reemplaza el dato manual
  // en cuanto el proveedor publique la ventana.
  private boolean providerPublishes(DeploymentRef deployment) {
    try {
      var credential = credentials.get(deployment.credentialId())
          .filter(value -> ACTIVE.equals(value.state()))
          .orElseThrow(() -> new IllegalStateException("La credencial no está activa"));
      var material = new ProviderCredentialMaterial(credential.providerKey(),
          credential.configuration(), secrets.resolve(credential.secretHandle()));
      return DeploymentCapabilityService.publishedWindow(deployment,
          registry.required(deployment.providerKey()).discoverModels(material)) != null;
    } catch (RuntimeException failure) {
      LOG.warn("No se pudo consultar el catálogo del proveedor [deploymentId={},motivo={}]",
          deployment.id(), failure.getClass().getSimpleName());
      return false;
    }
  }

  private static LimitsSnapshot snapshotOf(Map<String, Object> snapshot) {
    return new LimitsSnapshot(
        ((Number) snapshot.get(DeploymentCapabilityService.CONTEXT_WINDOW_TOKENS)).longValue(),
        (String) snapshot.get(DeploymentCapabilityService.TOKENIZER_ID),
        (String) snapshot.get(DeploymentCapabilityService.SNAPSHOT_VERSION_KEY),
        (String) snapshot.get(DeploymentCapabilityService.CHECKSUM_KEY),
        Instant.parse((String) snapshot.get(DeploymentCapabilityService.OBSERVED_AT)),
        (String) snapshot.get(DeploymentCapabilityService.SOURCE_KEY),
        UUID.fromString((String) snapshot.get(DeploymentCapabilityService.DECLARED_BY_KEY)),
        (String) snapshot.get(DeploymentCapabilityService.REASON_KEY));
  }

  private static String details(DeploymentRef deployment, Map<String, Object> snapshot) {
    Map<String, Object> details = new LinkedHashMap<>();
    details.put("credential_id", deployment.credentialId());
    details.put("provider_key", deployment.providerKey());
    details.put("model_id", deployment.modelId());
    for (String key : List.of(DeploymentCapabilityService.CONTEXT_WINDOW_TOKENS,
        DeploymentCapabilityService.TOKENIZER_ID, DeploymentCapabilityService.REASON_KEY)) {
      details.put(key, snapshot.get(key));
    }
    try {
      return JSON.writeValueAsString(details);
    } catch (JsonProcessingException exception) {
      throw new IllegalStateException("No se pudo serializar el detalle de auditoría", exception);
    }
  }

  /** Limits an administrator declares.
   * @param contextWindowTokens context window, in tokens
   * @param tokenizerId tokenizer supported by the estimator
   * @param reason justification kept in the audit trail */
  public record Declaration(long contextWindowTokens, String tokenizerId, String reason) {
  }

  // Snapshot stored by a manual declaration; source is always MANUAL.
  public record LimitsSnapshot(long contextWindowTokens, String tokenizerId, String snapshotVersion,
      String signature, Instant observedAt, String source, UUID declaredByUserId, String reason) {
  }
}
