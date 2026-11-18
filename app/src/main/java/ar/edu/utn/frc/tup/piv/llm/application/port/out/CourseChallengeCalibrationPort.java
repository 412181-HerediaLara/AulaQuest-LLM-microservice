package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.application.model.CourseChallengeCalibration;
import java.util.List;
import java.util.UUID;

/** Lectura de cómo se califica cada desafío de un curso. */
public interface CourseChallengeCalibrationPort {
  /** @param courseId curso
   * @return un ítem por desafío del curso (registrados y con calibración),
   *     ordenados por id */
  List<CourseChallengeCalibration> byCourse(UUID courseId);
}
