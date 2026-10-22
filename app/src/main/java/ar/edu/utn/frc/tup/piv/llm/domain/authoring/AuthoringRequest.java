package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Durable ChangeSet request: context, manifest, queue state and safe failure. */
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
