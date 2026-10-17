package ar.edu.utn.frc.tup.piv.llm.domain.calibration;

import java.util.UUID;

/** Skill operation stored as part of a challenge calibration overlay.
 * @param skillVersionId skill version
 * @param action operation
 * @param replacesSkillVersionId replaced version */
public record CalibrationSkillOverlay(UUID skillVersionId, String action,
    UUID replacesSkillVersionId) { }
