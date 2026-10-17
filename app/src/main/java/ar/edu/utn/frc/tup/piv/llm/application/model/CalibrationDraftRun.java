package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record CalibrationDraftRun(UUID id, UUID courseId, String stage, String state, int progress,
    UUID rubricVersionId, UUID goldenSetVersionId, UUID modelDeploymentId, BigDecimal maeFinal,
    Integer maxIndividualError, String reason, Instant createdAt, Instant finishedAt,
    String failureCode, String failureDetail, String expirationReason) { }
