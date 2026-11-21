package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.UUID;

/** Si el docente del curso deja que el alumno use su propia key en el
 * cuaderno. El interruptor lo construye otra persona: este puerto es lo único
 * que el cuaderno lee de él. */
public interface NotebookStudentKeySwitch {

  /** @param courseCohortId curso
   * @return si el alumno puede usar su propia key en el cuaderno del curso */
  boolean allows(UUID courseCohortId);
}
