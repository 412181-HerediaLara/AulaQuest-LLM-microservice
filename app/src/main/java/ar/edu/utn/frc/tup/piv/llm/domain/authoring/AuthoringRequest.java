package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Durable ChangeSet request with everything needed to execute it.
 * @param id durable UUID returned as {@code request_id}
 * @param courseCohortId cohort that pays for and limits the work
 * @param challengeId repository challenge
 * @param requestedBy delegated teacher
 * @param idempotencyKey caller key
 * @param payloadSha256 canonical request hash
 * @param baseRevision repository revision
 * @param snapshotSha256 manifest hash
 * @param instruction teacher instruction
 * @param snapshot files seen by LLM
 * @param status durable state
 * @param attempts generation attempts consumed
 * @param nextAttemptAt next allowed turn
 * @param claimedAt last claim instant
 * @param leaseUntil lease expiration
 * @param claimToken current claim token
 * @param traceRequestId originating {@code X-Request-Id}
 * @param traceparent originating W3C context
 * @param failure safe failure, or {@code null}
 * @param createdAt creation instant
 * @param updatedAt last state change instant
 * @param finishedAt terminal instant */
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
