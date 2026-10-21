package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import java.util.UUID;

/** Boundary hacia el dato de IA por cohorte (fuente: courses-service). */
public interface CourseAiModePort {
  /** Resuelve si la cohorte usa IA. Nunca lanza: ante cualquier falla devuelve
   * {@link CourseAiMode#UNKNOWN}, que quien decide el camino trata como sin IA.
   * @param courseCohortId id del curso/cohorte
   * @return el modo de IA de la cohorte */
  CourseAiMode modeOf(UUID courseCohortId);

  /** Indica si la cohorte se trata como con IA por configuración de demo, sin
   * consultar a Courses. Quien no fuerza cohortes no necesita redefinirlo.
   * @param courseCohortId id del curso/cohorte
   * @return {@code true} solo si la cohorte está forzada con IA */
  default boolean forcesAi(UUID courseCohortId) {
    return false;
  }
}
