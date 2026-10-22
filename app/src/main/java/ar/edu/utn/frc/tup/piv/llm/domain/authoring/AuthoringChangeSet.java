package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

import java.util.List;
import java.util.UUID;

/** Validated schema v1 ChangeSet with its request context and file operations. */
public record AuthoringChangeSet(
    int schemaVersion,
    UUID requestId,
    UUID courseCohortId,
    UUID challengeId,
    String baseRevision,
    String snapshotSha256,
    String summary,
    List<AuthoringOperation> operations) { }
