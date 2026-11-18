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
  /** Alinea los adjuntos activos del curso con las versiones de la foto de la
   * corrida activada: la calibración vigente es la verdad. No hace nada si la
   * corrida no tiene foto (corridas anteriores a la foto de skills).
   * @param courseId curso de la corrida
   * @param runId corrida que pasa a ser la vigente
   */
  void alignCourseSkills(UUID courseId, UUID runId);

  /** Indica si la corrida rige al curso con una foto de skills que ya no
   * coincide con las skills activas del curso. Una corrida que no rige, o sin
   * foto de skills, no figura como desactualizada.
   * @param courseId curso de la corrida
   * @param runId corrida a consultar
   * @return true si la foto de la vigente difiere de los adjuntos actuales
   */
  boolean isGoverningSkillsOutdated(UUID courseId, UUID runId);
}
