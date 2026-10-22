package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.AuthoringChangeSet;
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
   * @param challengeId desafío
   * @param requestedBy docente delegado
   * @param idempotencyKey clave del llamador
   * @param payloadSha256 huella canónica
   * @param baseRevision revisión del repositorio
   * @param snapshotSha256 hash del manifiesto
   * @param instruction instrucción del docente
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
   * @param created si se creó ahora */
  record Saved(AuthoringRequest request, String payloadSha256, boolean created) { }

  /** ChangeSet persistido.
   * @param contentJson JSON validado con claves snake_case
   * @param contentSha256 hash del JSON
   * @param deploymentId deployment que lo generó
   * @param provider proveedor
   * @param modelId modelo */
  record StoredChangeSet(
      String contentJson, String contentSha256, UUID deploymentId, String provider, String modelId) { }

  /**
   * @param request pedido a guardar
   * @return el pedido y si se creó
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
   * Toma un pedido pendiente o uno cuyo lease venció, sólo si su cohorte no
   * superó el máximo de jobs vigentes.
   * @param lease duración del lease
   * @param maxConcurrentPerCohort máximo de jobs simultáneos por cohorte
   * @return el pedido reclamado, si hay
   */
  Optional<AuthoringRequest> claimNext(Duration lease, int maxConcurrentPerCohort);

  /**
   * @param id pedido
   * @param attempt intento que lo terminó
   * @param changeSet ChangeSet validado
   * @param contentJson JSON validado
   * @param contentSha256 hash del JSON
   * @param deploymentId deployment usado
   * @param provider proveedor
   * @param modelId modelo
   * @return falso si el pedido ya no es de ese intento
   */
  boolean markReady(
      UUID id,
      int attempt,
      AuthoringChangeSet changeSet,
      String contentJson,
      String contentSha256,
      UUID deploymentId,
      String provider,
      String modelId);

  /**
   * @param id pedido
   * @param attempt intento que falló
   * @param delay espera antes del próximo intento
   * @param code código seguro
   * @param detail detalle seguro
   * @return falso si el pedido ya no es de ese intento
   */
  boolean retryLater(UUID id, int attempt, Duration delay, String code, String detail);

  /**
   * @param id pedido
   * @param attempt intento que falló
   * @param code código seguro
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
