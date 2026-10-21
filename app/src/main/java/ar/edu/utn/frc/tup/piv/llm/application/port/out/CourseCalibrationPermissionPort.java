package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.CalibrationPermission;
import java.util.UUID;

/** Boundary hacia el permiso de calibración de una cohorte (Courses).
 * Solo lo usa calibración; el resto decide con {@link CourseAiModePort}. */
public interface CourseCalibrationPermissionPort {
  /** Resuelve si la cohorte puede gastar IA en calibración. Nunca lanza: ante
   * cualquier falla devuelve {@link CalibrationPermission#UNAVAILABLE}, que
   * quien decide el camino trata como sin permiso.
   * @param courseCohortId id del curso/cohorte
   * @return el permiso de calibración de la cohorte */
  CalibrationPermission permissionOf(UUID courseCohortId);
}
