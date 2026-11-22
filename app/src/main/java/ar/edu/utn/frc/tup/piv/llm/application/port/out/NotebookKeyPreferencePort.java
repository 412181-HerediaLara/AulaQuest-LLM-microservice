package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookKeySource;
import java.util.Optional;
import java.util.UUID;

/** Con qué key eligió el alumno que le responda el cuaderno de un curso (V328).
 * Toda lectura y escritura lleva la organización. */
public interface NotebookKeyPreferencePort {

  /** @param organizationId organización del alumno
   * @param courseCohortId curso
   * @param studentId alumno
   * @return lo que eligió, o vacío si nunca eligió */
  Optional<NotebookKeySource> find(UUID organizationId, UUID courseCohortId, UUID studentId);

  /** Guarda o reemplaza la elección; repetirla no cambia nada más que la fecha.
   * @param organizationId organización del alumno
   * @param courseCohortId curso
   * @param studentId alumno
   * @param source key elegida */
  void save(UUID organizationId, UUID courseCohortId, UUID studentId, NotebookKeySource source);
}
