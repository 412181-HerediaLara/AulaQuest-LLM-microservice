package ar.edu.utn.frc.tup.piv.llm.application.port.out;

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
      return aiEnabled && "APPROVED".equalsIgnoreCase(calibrationStatus);
    }
  }

  /** @param aiEnabled intención del docente
   * @param calibrationStatus estado de calibración
   * @return puerto con estado fijo para pruebas */
  static CourseAiEnabledPort fixed(boolean aiEnabled, String calibrationStatus) {
    return new CourseAiEnabledPort() {
      @Override
      public Optional<Boolean> findAiEnabled(UUID courseCohortId) {
        return Optional.of(aiEnabled);
      }

      @Override
      public Optional<CourseAiStatus> findStatus(UUID courseCohortId) {
        return Optional.of(new CourseAiStatus(aiEnabled, calibrationStatus));
      }
    };
  }

  /** @return puerto vacío para pruebas */
  static CourseAiEnabledPort empty() {
    return new CourseAiEnabledPort() {
      @Override
      public Optional<Boolean> findAiEnabled(UUID courseCohortId) {
        return Optional.empty();
      }

      @Override
      public Optional<CourseAiStatus> findStatus(UUID courseCohortId) {
        return Optional.empty();
      }
    };
  }
}
