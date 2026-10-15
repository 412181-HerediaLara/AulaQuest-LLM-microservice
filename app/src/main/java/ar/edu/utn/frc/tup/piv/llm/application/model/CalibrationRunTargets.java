package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.util.UUID;

/** Published rubric and Golden Set selected by a calibration run.
 * @param rubricVersionId selected rubric version
 * @param goldenSetVersionId selected Golden Set version */
public record CalibrationRunTargets(UUID rubricVersionId, UUID goldenSetVersionId) { }
