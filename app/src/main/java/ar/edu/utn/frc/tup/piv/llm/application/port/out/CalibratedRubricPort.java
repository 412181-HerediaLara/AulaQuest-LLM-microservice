package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.Optional;
import java.util.UUID;

/** Resuelve la calibración vigente de un intento: de ella salen la rúbrica, las
 * instrucciones docentes y las skills, y es la que se congela en el primer
 * intento calificado de un desafío. */
public interface CalibratedRubricPort {
  /** Busca la calibración que rige al desafío: la asignada si está aprobada o
   * congelada (aunque haya vencido); si no, la activa del curso. Solo cuentan
   * corridas aprobadas, salvo la congelada, que se conserva.
   * @param challengeId desafío del intento, o null si el evento no lo trae
   * @param courseCohortId curso/cohorte del intento
   * @return la corrida que rige y su rúbrica, si existe */
  Optional<GoverningCalibration> governingOf(UUID challengeId, UUID courseCohortId);

  /** Congela la calibración del primer intento calificado (no-op por defecto).
   * @param courseCohortId curso del intento
   * @param challengeId desafío del intento
   * @param attemptId primer intento calificado
   * @param calibrationRunId corrida que rigió la evaluación
   * @return true si esta llamada congeló */
  default boolean freezeOnFirstGradedAttempt(
      UUID courseCohortId, UUID challengeId, UUID attemptId, UUID calibrationRunId) {
    return false;
  }

  /** La calibración que rige una evaluación.
   * @param rubricVersionId versión de rúbrica de la corrida
   * @param calibrationRunId corrida de la que salen rúbrica, instrucciones y skills
   * @param teacherPrompt si la corrida se calibró con las instrucciones
   *     docentes; las anteriores a ese cambio no las vieron y se corrigen sin
   *     ellas */
  record GoverningCalibration(UUID rubricVersionId, UUID calibrationRunId, boolean teacherPrompt) { }
}
