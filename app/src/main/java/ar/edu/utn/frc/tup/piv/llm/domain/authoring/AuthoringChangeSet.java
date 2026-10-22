package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

import java.util.List;
import java.util.UUID;

/** Validated ChangeSet returned by LLM to Practical.
 * @param schemaVersion contract version, exactly 1
 * @param requestId durable LLM request UUID
 * @param courseCohortId request cohort
 * @param challengeId request challenge
 * @param baseRevision repository revision seen when requesting
 * @param snapshotSha256 hash of the sent manifest
 * @param summary readable proposal summary
 * @param operations file changes */
public record AuthoringChangeSet(
    int schemaVersion,
    UUID requestId,
    UUID courseCohortId,
    UUID challengeId,
    String baseRevision,
    String snapshotSha256,
    String summary,
    List<AuthoringOperation> operations) { }
