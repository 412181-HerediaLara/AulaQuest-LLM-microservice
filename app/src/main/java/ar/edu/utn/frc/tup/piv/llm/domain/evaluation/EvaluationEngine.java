package ar.edu.utn.frc.tup.piv.llm.domain.evaluation;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;

/** Motor con el que se evalúa un intento. Lo decide el modo de IA que
 * informa Cursos y no hay respaldo entre motores: si el elegido falla, el
 * intento espera, nunca pasa al otro. */
public enum EvaluationEngine {
  /** Modelo evaluador, por el AI Gateway. */
  MODEL,
  /** Motor de reglas, sin ningún modelo. */
  RULES;

  /** Sin dato del curso se evalúa con modelo, como hasta ahora.
   * @param mode modo de IA del curso, o null si no se pudo resolver
   * @return {@code RULES} solo si el curso es sin IA; si no, {@code MODEL} */
  public static EvaluationEngine forCourse(CourseAiMode mode) {
    return mode == CourseAiMode.NO_AI ? RULES : MODEL;
  }
}
