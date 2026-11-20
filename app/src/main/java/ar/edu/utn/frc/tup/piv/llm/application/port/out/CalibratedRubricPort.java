package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.CertifiedDeployments;
import ar.edu.utn.frc.tup.piv.llm.application.EvaluationProfile;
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

  /** Los despliegues con que esa corrida certificó a A, B y el árbitro.
   * @param calibrationRunId corrida que rige la evaluación
   * @return los despliegues certificados; {@link CertifiedDeployments#NONE} si la
   *     corrida no los guardó */
  default CertifiedDeployments certifiedDeploymentsOf(UUID calibrationRunId) {
    return CertifiedDeployments.NONE;
  }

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

  // La calibración que rige una evaluación. Componentes: versión de rúbrica de
  // la corrida; corrida de la que salen rúbrica, instrucciones y skills; si se
  // calibró con las instrucciones docentes (las corridas anteriores no las
  // vieron y se corrigen sin ellas); y el perfil de evaluación con el que se
  // certificó (nulo si es anterior al perfil: se aplica el legacy).
  record GoverningCalibration(UUID rubricVersionId, UUID calibrationRunId, boolean teacherPrompt,
      EvaluationProfile profile) {
    /** Calibración sin perfil guardado (anterior al perfil de evaluación).
     * @param rubricVersionIdParam rúbrica de la corrida
     * @param calibrationRunIdParam corrida
     * @param teacherPromptParam si se calibró con las instrucciones docentes */
    public GoverningCalibration(UUID rubricVersionIdParam, UUID calibrationRunIdParam,
        boolean teacherPromptParam) {
      this(rubricVersionIdParam, calibrationRunIdParam, teacherPromptParam, null);
    }
  }
}
