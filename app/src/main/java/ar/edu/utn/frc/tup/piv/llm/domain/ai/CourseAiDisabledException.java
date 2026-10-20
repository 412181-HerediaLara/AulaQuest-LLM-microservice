package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import java.util.UUID;

/**
 * Una llamada de IA atribuida a un curso sin IA (NO_AI o UNKNOWN).
 * No expone cuál de los dos modos internos disparó la excepción.
 */
public final class CourseAiDisabledException extends RuntimeException {

  /** Identificador de la cohorte que no tiene IA habilitada. */
  private final UUID courseCohortId;
  /** Dominio funcional de la llamada; nunca null. */
  private final AiCallDomain domain;

  /**
   * Crea la excepción con el curso y el dominio de la llamada.
   *
   * @param courseCohortIdParam identificador de la cohorte sin IA
   * @param domainParam         dominio funcional de la llamada; si es null se usa
   *                            {@link AiCallDomain#UNATTRIBUTED}
   */
  public CourseAiDisabledException(UUID courseCohortIdParam, AiCallDomain domainParam) {
    super("AI disabled for course");
    this.courseCohortId = courseCohortIdParam;
    this.domain = domainParam != null ? domainParam : AiCallDomain.UNATTRIBUTED;
  }

  /**
   * @return identificador de la cohorte sin IA habilitada
   */
  public UUID courseCohortId() {
    return courseCohortId;
  }

  /**
   * @return dominio funcional de la llamada; nunca null
   */
  public AiCallDomain domain() {
    return domain;
  }
}
