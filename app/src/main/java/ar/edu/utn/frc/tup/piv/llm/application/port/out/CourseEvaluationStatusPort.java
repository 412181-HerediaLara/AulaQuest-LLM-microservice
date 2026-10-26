package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.ActiveCalibration;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.ChallengeAssignment;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.PendingEvaluation;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Consulta el estado de evaluación de un curso. */
public interface CourseEvaluationStatusPort {
  /** Finds the active calibration for a course.
   * @param courseId owning course
   * @return active calibration when configured */
  Optional<ActiveCalibration> activeCalibration(UUID courseId);

  /** Lists assigned challenges for a course.
   * @param courseId owning course
   * @return challenge assignments */
  List<ChallengeAssignment> assignments(UUID courseId);

  /** Lists pending evaluations for a course.
   * @param courseId owning course
   * @return pending evaluations */
  List<PendingEvaluation> pendingEvaluations(UUID courseId);
}
