package ar.edu.utn.frc.tup.piv.llm.application.model;

import ar.edu.utn.frc.tup.piv.llm.domain.calibration.ChallengeGoverning;
import java.time.Instant;
import java.util.UUID;

/** @param challengeId desafío del curso
 * @param governing hereda, propia o congelado
 * @param calibrationRunId corrida que lo rige, o {@code null}
 * @param state estado de esa corrida, o {@code null}
 * @param frozenAt cuándo se congeló, o {@code null}
 * @param courseCalibrationNewer la del curso es más nueva que la del desafío */
public record CourseChallengeCalibration(UUID challengeId, ChallengeGoverning governing,
    UUID calibrationRunId, String state, Instant frozenAt, boolean courseCalibrationNewer) { }
