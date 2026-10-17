package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.util.UUID;

/** Rubric, Golden Set and deployment selected for a calibration run.
 * @param rubricVersionId selected rubric
 * @param goldenSetVersionId selected Golden Set
 * @param modelDeploymentId selected deployment */
public record CalibrationRunTarget(
    UUID rubricVersionId, UUID goldenSetVersionId, UUID modelDeploymentId) { }
