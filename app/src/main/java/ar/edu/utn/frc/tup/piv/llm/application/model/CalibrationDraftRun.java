package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Run details returned after dispatching a calibration draft.
 * @param id run identifier
 * @param courseId course scope
 * @param stage run stage
 * @param state lifecycle state
 * @param progress progress percentage
 * @param rubricVersionId selected rubric
 * @param goldenSetVersionId selected Golden Set
 * @param modelDeploymentId selected model deployment
 * @param maeFinal final MAE
 * @param maxIndividualError maximum individual error
 * @param reason run reason
 * @param createdAt creation time
 * @param finishedAt completion time
 * @param failureCode failure code
 * @param failureDetail failure detail
 * @param expirationReason expiration reason
 */
@SuppressWarnings("PMD.CommentSize")
public record CalibrationDraftRun(UUID id, UUID courseId, String stage, String state, int progress,
    UUID rubricVersionId, UUID goldenSetVersionId, UUID modelDeploymentId, BigDecimal maeFinal,
    Integer maxIndividualError, String reason, Instant createdAt, Instant finishedAt,
    String failureCode, String failureDetail, String expirationReason) { }
