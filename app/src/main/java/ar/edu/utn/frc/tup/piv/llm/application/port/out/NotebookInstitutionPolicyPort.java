package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookInstitutionPolicy;
import java.util.UUID;

/** Lo que fija el ADMIN del cuaderno para la organización de un curso. */
public interface NotebookInstitutionPolicyPort {

  /** @param courseCohortId curso; decide su organización
   * @return lo guardado por el ADMIN, o los valores del servicio si no guardó nada */
  NotebookInstitutionPolicy forCourse(UUID courseCohortId);
}
