package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.UUID;

/** Assigns an active calibration to a challenge. */
public interface ChallengeCalibrationAssignmentPort {
  /** @param challenge challenge to enable
   * @param course course that owns the challenge
   * @return whether an active calibration was assigned */
  boolean assignActive(UUID challenge, UUID course);

  /** Migrates unlocked challenges to an activated run.
   * @param course owning course
   * @param run activated calibration run
   * @param challenges approved challenge IDs
   * @return number of assignments migrated
   */
  int migrate(UUID course, UUID run, java.util.Set<UUID> challenges);
}
