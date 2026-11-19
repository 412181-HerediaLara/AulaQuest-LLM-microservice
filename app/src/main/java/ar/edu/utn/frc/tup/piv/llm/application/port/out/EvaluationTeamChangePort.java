package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.List;
import java.util.UUID;

/** Cursos con calibración vigente a los que el cambio del segundo evaluador o del
 * árbitro les deja un equipo distinto del que certificó. */
public interface EvaluationTeamChangePort {

  /** @param courseId curso
   * @return su calibración vigente con los desafíos del curso; vacío si no tiene */
  java.util.Optional<Affected> forCourse(UUID courseId);

  // Cursos de la organización del que cambia, con calibración vigente, que no
  // personalizan la función y siguen la global.
  /** @param function función en minúscula, p. ej. {@code evaluator_b}
   * @return los cursos que siguen la global */
  List<Affected> followingGlobal(String function);

  /** @param courseId curso con calibración vigente
   * @param challengeIds desafíos del curso */
  record Affected(UUID courseId, List<UUID> challengeIds) {
    /** Copia defensiva. */
    public Affected {
      challengeIds = List.copyOf(challengeIds);
    }
  }
}
