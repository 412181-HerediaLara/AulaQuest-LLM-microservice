package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** @param id stability group identifier
 * @param state group state
 * @param maeSpread spread of MAE across runs
 * @param createdAt creation moment
 * @param finishedAt completion moment, or null
 * @param runs runs of the group */
public record CalibrationStabilityGroup(
    UUID id, String state, BigDecimal maeSpread, Instant createdAt, Instant finishedAt,
    List<CalibrationRunView> runs) { }
