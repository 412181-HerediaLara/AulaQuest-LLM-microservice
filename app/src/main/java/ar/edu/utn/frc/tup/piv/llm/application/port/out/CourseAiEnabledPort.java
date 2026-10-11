package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.Optional;
import java.util.UUID;

/** Dato de Courses: si un curso-cohorte usa IA. */
public interface CourseAiEnabledPort {

  /** @param courseCohortId curso-cohorte consultado
   * @return si el curso usa IA, o vacio si el dato no se conoce */
  Optional<Boolean> findAiEnabled(UUID courseCohortId);
}
