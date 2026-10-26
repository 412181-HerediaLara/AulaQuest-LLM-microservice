package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import java.util.UUID;

/**
 * La cohorte consultada no existe o está dada de baja en Cursos. Se distingue de
 * {@link CourseAiDisabledException}: la cohorte no existe, no es que tenga la IA
 * apagada.
 */
public final class CourseCohortNotFoundException extends RuntimeException {

  /** Versión de serialización, fija porque la clase no persiste estado. */
  private static final long serialVersionUID = 1L;

  /** Identificador de la cohorte que no existe. */
  private final UUID cohortId;

  /** @param courseCohortIdParam identificador de la cohorte inexistente */
  public CourseCohortNotFoundException(UUID courseCohortIdParam) {
    super("Course cohort not found");
    this.cohortId = courseCohortIdParam;
  }

  /** @return identificador de la cohorte inexistente */
  public UUID courseCohortId() {
    return cohortId;
  }
}
