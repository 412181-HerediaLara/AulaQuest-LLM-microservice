package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Pedido durable de un ChangeSet, con todo lo necesario para ejecutarlo.
 * @param id UUID durable que se devuelve como {@code request_id}
 * @param courseCohortId cohorte que paga y limita el trabajo
 * @param challengeId desafío del repositorio
 * @param requestedBy docente delegado
 * @param idempotencyKey clave del llamador
 * @param payloadSha256 huella canónica del pedido
 * @param baseRevision revisión del repositorio
 * @param snapshotSha256 hash del manifiesto
 * @param instruction instrucción del docente
 * @param snapshot archivos vistos por LLM
 * @param status estado durable
 * @param attempts intentos de generación consumidos
 * @param nextAttemptAt próximo turno permitido
 * @param claimedAt instante del último claim
 * @param leaseUntil vencimiento del lease
 * @param claimToken token del claim vigente
 * @param traceRequestId {@code X-Request-Id} de origen
 * @param traceparent contexto W3C de origen
 * @param failure fallo seguro, o {@code null}
 * @param createdAt alta
 * @param updatedAt último cambio de estado
 * @param finishedAt fin terminal */
public record AuthoringRequest(
    UUID id,
    UUID courseCohortId,
    UUID challengeId,
    UUID requestedBy,
    String idempotencyKey,
    String payloadSha256,
    String baseRevision,
    String snapshotSha256,
    String instruction,
    List<SnapshotFile> snapshot,
    AuthoringStatus status,
    int attempts,
    Instant nextAttemptAt,
    Instant claimedAt,
    Instant leaseUntil,
    UUID claimToken,
    String traceRequestId,
    String traceparent,
    AuthoringFailure failure,
    Instant createdAt,
    Instant updatedAt,
    Instant finishedAt) { }
