package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Loads and expires calibration runs affected by changed evaluation targets. */
public interface CalibrationExpirationPort {
  /** @param familyId rubric family
   * @return active runs of the family */
  List<UUID> byRubricFamily(UUID familyId);

  /** @param familyId golden set family
   * @return active runs of the family */
  List<UUID> byGoldenSetFamily(UUID familyId);

  /** @param courseId course whose skills changed
   * @return active runs of the course */
  List<UUID> byCourseSkills(UUID courseId);

  /** @return active runs that reached their time limit */
  List<UUID> byTimeLimit();

  /** @param runId run to expire
   * @param reason expiration reason */
  void expire(UUID runId, String reason);

  /** @param runId run to inspect
   * @return stage of the run, or empty */
  Optional<String> stage(UUID runId);

  /** @param runId run to inspect
   * @return active course of the run, or null */
  UUID activeCourse(UUID runId);

  /** @param courseId course that owns the run
   * @param runId run to inspect
   * @return active activation id, or null */
  UUID activeActivation(UUID courseId, UUID runId);
}
