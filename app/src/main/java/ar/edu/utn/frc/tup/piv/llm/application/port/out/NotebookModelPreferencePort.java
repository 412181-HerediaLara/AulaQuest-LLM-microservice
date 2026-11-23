package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.Optional;
import java.util.UUID;

/** Modelo que eligió el alumno para el cuaderno de un curso (V330).
 * Toda lectura y escritura lleva la organización. */
public interface NotebookModelPreferencePort {

  /** @param organizationId organización del alumno
   * @param courseCohortId curso
   * @param studentId alumno
   * @return el despliegue que eligió, o vacío si nunca eligió */
  Optional<UUID> find(UUID organizationId, UUID courseCohortId, UUID studentId);

  /** Guarda o reemplaza la elección; repetirla no cambia nada más que la fecha.
   * @param organizationId organización del alumno
   * @param courseCohortId curso
   * @param studentId alumno
   * @param deploymentId despliegue elegido */
  void save(UUID organizationId, UUID courseCohortId, UUID studentId, UUID deploymentId);

  /** Borra la elección: vuelve el modelo por defecto.
   * @param organizationId organización del alumno
   * @param courseCohortId curso
   * @param studentId alumno */
  void delete(UUID organizationId, UUID courseCohortId, UUID studentId);
}
