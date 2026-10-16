package ar.edu.utn.frc.tup.piv.llm.application.requiredresource;

import ar.edu.utn.frc.tup.piv.llm.domain.requiredresource.RequiredResource;
import java.util.Optional;
import java.util.UUID;

/** Reads calibration facts owned by this service. */
public interface RequiredResourceCalibrationPort {
  /** Reads the calibration of a registered resource.
   * @param resource registered resource
   * @return calibration state, when any */
  Optional<CalibrationStatus> status(RequiredResource resource);

  /** Reads the active calibration of a course.
   * @param courseCohortId course cohort identity
   * @return active calibration, when any */
  Optional<CalibrationStatus> courseStatus(UUID courseCohortId);

  /** Reads the calibration assigned to a challenge in a course.
   * @param challengeId challenge identity
   * @param courseCohortId course cohort identity
   * @return challenge calibration, when any */
  Optional<CalibrationStatus> challengeStatus(UUID challengeId, UUID courseCohortId);

  /** Contract calibration status.
   * @param state contract calibration state
   * @param calibrationId effective calibration run id
   */
  record CalibrationStatus(String state, UUID calibrationId) { }
}
