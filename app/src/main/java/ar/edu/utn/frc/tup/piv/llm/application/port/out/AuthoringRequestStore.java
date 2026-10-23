package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.SnapshotFile;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Persistence and queue for ChangeSet requests. */
public interface AuthoringRequestStore {
  // New request to persist with its idempotency key and trace context.
  record NewRequest(
      UUID courseCohortId,
      UUID challengeId,
      UUID requestedBy,
      String idempotencyKey,
      String payloadSha256,
      String baseRevision,
      String snapshotSha256,
      String instruction,
      List<SnapshotFile> snapshot,
      String requestId,
      String traceparent) { }

  /** Stored request, its payload hash and whether it was created now.
   * @param request stored request
   * @param payloadSha256 canonical payload hash
   * @param created whether it was created now */
  record Saved(AuthoringRequest request, String payloadSha256, boolean created) { }

  /** Persisted validated ChangeSet with its audit metadata.
   * @param contentJson validated JSON with snake_case keys
   * @param contentSha256 JSON hash
   * @param deploymentId deployment that produced it
   * @param provider provider key
   * @param modelId model id */
  record StoredChangeSet(
      String contentJson, String contentSha256, UUID deploymentId, String provider, String modelId) { }

  // Validated ChangeSet ready to persist with its audit metadata.
  record ReadyChangeSet(
      int schemaVersion,
      String contentJson,
      String contentSha256,
      UUID deploymentId,
      String provider,
      String modelId) { }

  /**
   * @param request pedido a guardar
   * @return the request and whether it was created
   */
  Saved saveIfAbsent(NewRequest request);

  /**
   * @param courseCohortId cohorte
   * @param requestedBy docente
   * @param idempotencyKey clave
   * @return el pedido guardado con esa clave, si existe
   */
  Optional<Saved> findByKey(UUID courseCohortId, UUID requestedBy, String idempotencyKey);

  /**
   * @param courseCohortId cohorte
   * @param requestedBy docente
   * @param id pedido
   * @return el pedido del docente en la cohorte, si existe
   */
  Optional<AuthoringRequest> find(UUID courseCohortId, UUID requestedBy, UUID id);

  /**
   * Claims a pending request or one whose lease expired, only when its cohort
   * has not exceeded the maximum active jobs.
   * @param lease lease duration
   * @param maxConcurrentPerCohort maximum simultaneous jobs per cohort
   * @param maxAttempts maximum total attempts per request
   * @return the claimed request, if any
   */
  Optional<AuthoringRequest> claimNext(
      Duration lease, int maxConcurrentPerCohort, int maxAttempts);

  /**
   * Marks requests that already consumed every attempt as FAILED instead of
   * claiming them again.
   * @param maxAttempts maximum total attempts per request
   * @return how many requests were failed
   */
  int failExhausted(int maxAttempts);

  /**
   * @param id pedido
   * @param attempt attempt that finished it
   * @param ready validated ChangeSet and its audit metadata
   * @return falso si el pedido ya no es de ese intento
   */
  boolean markReady(UUID id, int attempt, ReadyChangeSet ready);

  /**
   * @param id pedido
   * @param attempt attempt that failed
   * @param delay wait before the next attempt
   * @param code safe code
   * @param detail detalle seguro
   * @return falso si el pedido ya no es de ese intento
   */
  boolean retryLater(UUID id, int attempt, Duration delay, String code, String detail);

  /**
   * @param id pedido
   * @param attempt attempt that failed
   * @param code safe code
   * @param detail detalle seguro
   * @return falso si el pedido ya no es de ese intento
   */
  boolean fail(UUID id, int attempt, String code, String detail);

  /**
   * @param requestId UUID durable del pedido
   * @return el ChangeSet guardado, si existe
   */
  Optional<StoredChangeSet> findChangeSet(UUID requestId);
}
