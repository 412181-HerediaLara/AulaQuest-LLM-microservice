package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Writes the certified capability snapshot of a model deployment.
 * The metadata lives in the service-owned PostgreSQL database and is consumed
 * by {@link ProviderCapabilityPort}. */
public interface DeploymentCapabilityPort {

  /** Deployments whose certified snapshot is absent, unusable or stale.
   * @param limit maximum number of rows to return
   * @param excludedIds deployments currently under backoff, skipped by the query
   * @param staleBefore snapshots observed before this instant are re-certified, so a
   *     provider that changes the window of an alias is picked up
   * @return candidates ordered by creation time
   */
  List<DeploymentRef> findUncertified(int limit, Collection<UUID> excludedIds,
      Instant staleBefore);

  /** Merges a snapshot into the deployment capabilities, preserving other keys.
   * @param deploymentId deployment being certified
   * @param snapshot certified fields to merge
   */
  void mergeSnapshot(UUID deploymentId, Map<String, Object> snapshot);

  /** Finds a live deployment of a credential with its stored capabilities.
   * @param credentialId credential that must own the deployment
   * @param deploymentId deployment to look up
   * @return the deployment, or empty if missing, archived or of another
   *     credential */
  Optional<StoredDeployment> find(UUID credentialId, UUID deploymentId);

  /** Removes every snapshot key; others such as kind are preserved.
   * @param deploymentId deployment to return to the uncertified state */
  void clearSnapshot(UUID deploymentId);

  /** Deployment reference with the capabilities as stored.
   * @param ref deployment identity
   * @param capabilities raw JSONB capabilities */
  record StoredDeployment(DeploymentRef ref, Map<String, Object> capabilities) {
  }

  // Minimal deployment data required to certify a provider model.
  /** @param id deployment identifier
   * @param providerKey installed provider adapter key
   * @param modelId model identifier published by the provider
   * @param modelVersion stored deployment version; never overwritten here
   * @param credentialId credential that owns the deployment
   * @param limitsSource source of the stored snapshot, or null
   */
  record DeploymentRef(UUID id, String providerKey, String modelId, String modelVersion,
      UUID credentialId, String limitsSource) {
    /** Reference without snapshot provenance.
     * @param idParam deployment identifier
     * @param providerKeyParam provider adapter key
     * @param modelIdParam model identifier
     * @param modelVersionParam stored deployment version
     * @param credentialIdParam owning credential
     */
    public DeploymentRef(UUID idParam, String providerKeyParam, String modelIdParam,
        String modelVersionParam, UUID credentialIdParam) {
      this(idParam, providerKeyParam, modelIdParam, modelVersionParam, credentialIdParam, null);
    }
  }
}
