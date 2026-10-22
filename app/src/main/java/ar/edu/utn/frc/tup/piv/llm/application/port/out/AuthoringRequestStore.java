package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringRequest;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.SnapshotFile;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Persistencia y cola de los pedidos de ChangeSet. */
public interface AuthoringRequestStore {
  /** Pedido nuevo a guardar.
   * @param courseCohortId cohorte
   * @param challengeId challenge
   * @param requestedBy docente delegado
   * @param idempotencyKey clave del llamador
   * @param payloadSha256 canonical hash
   * @param baseRevision repository revision
   * @param snapshotSha256 hash del manifiesto
   * @param instruction teacher instruction
   * @param snapshot archivos del manifiesto
   * @param requestId {@code X-Request-Id} de origen
   * @param traceparent contexto W3C de origen */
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

  /** Resultado de guardar.
   * @param request pedido nuevo o el existente con la misma clave
   * @param payloadSha256 huella del pedido guardado
   * @param created whether it was created now */
  record Saved(AuthoringRequest request, String payloadSha256, boolean created) { }

  /** ChangeSet persistido.
   * @param contentJson JSON validado con claves snake_case
   * @param contentSha256 hash del JSON
   * @param deploymentId deployment that produced it
   * @param provider proveedor
   * @param modelId modelo */
  record StoredChangeSet(
      String contentJson, String contentSha256, UUID deploymentId, String provider, String modelId) { }

  /** Validated ChangeSet ready to persist with its audit metadata.
   * @param schemaVersion contract version
   * @param contentJson JSON validado
   * @param contentSha256 hash del JSON
   * @param deploymentId deployment usado
   * @param provider proveedor
   * @param modelId modelo */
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
