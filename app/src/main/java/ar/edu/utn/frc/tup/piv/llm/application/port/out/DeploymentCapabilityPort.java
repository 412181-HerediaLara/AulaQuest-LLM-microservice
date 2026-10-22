package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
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

  /** Minimal deployment data required to certify a provider model.
   * @param id deployment identifier
   * @param providerKey installed provider adapter key
   * @param modelId model identifier published by the provider
   * @param modelVersion stored deployment version; never overwritten here
   * @param credentialId credential that owns the deployment
   */
  record DeploymentRef(UUID id, String providerKey, String modelId, String modelVersion,
      UUID credentialId) {
  }
}
