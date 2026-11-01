package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import java.util.Optional;
import java.util.UUID;

/** Dato de Courses: si un curso-cohorte usa IA y su estado de calibración. */
@FunctionalInterface
public interface CourseAiEnabledPort {

  /** @param courseCohortId curso-cohorte consultado
   * @return si el curso usa IA, o vacio si el dato no se conoce */
  Optional<Boolean> findAiEnabled(UUID courseCohortId);

  /** Implementación por defecto que consulta {@link #findAiEnabled(UUID)}
   * y asume estado no calibrado ("UNKNOWN") para respetar el principio
   * fail-closed si la implementación no provee estado de calibración.
   *
   * @param courseCohortId curso-cohorte consultado
   * @return estado de IA y calibración, o vacío si no se conoce */
  default Optional<CourseAiStatus> findStatus(UUID courseCohortId) {
    Optional<Boolean> enabled = findAiEnabled(courseCohortId);
    if (enabled == null || enabled.isEmpty()) {
      return Optional.empty();
    }
    return Optional.of(new CourseAiStatus(enabled.get(), "UNKNOWN"));
  }

  /** Estado de IA y calibración de la cohorte.
   * @param aiEnabled si el docente quiere usar IA
   * @param calibrationStatus estado de calibración informado por Cursos */
  record CourseAiStatus(boolean aiEnabled, String calibrationStatus) {
    /** @return true si el docente quiere IA y la calibración está aprobada */
    public boolean isEffective() {
      return aiEnabled && CourseAiMode.isCalibrationApproved(calibrationStatus);
    }
  }
}
