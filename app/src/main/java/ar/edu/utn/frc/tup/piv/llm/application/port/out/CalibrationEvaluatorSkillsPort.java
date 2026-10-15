package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationEvaluatorSkill;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Reads active evaluator skills and records the version used by a run. */
public interface CalibrationEvaluatorSkillsPort {
  /** Finds skills available for calibration.
   * @param courseId course identifier
   * @return active evaluator skills
   */
  List<CalibrationEvaluatorSkill> findActiveCalibrationSkills(UUID courseId);
  /** Records the skill version used by a run.
   * @param runId run identifier
   * @param version skill version
   */
  void saveCalibrationSkillsVersion(UUID runId, String version);
  /** Reads the skill version used by a run.
   * @param runId run identifier
   * @return recorded version when present
   */
  Optional<String> findCalibrationSkillsVersion(UUID runId);
  /** Locks the skills used for a course.
   * @param courseId course identifier
   */
  void lockCalibrationSkills(UUID courseId);
}
