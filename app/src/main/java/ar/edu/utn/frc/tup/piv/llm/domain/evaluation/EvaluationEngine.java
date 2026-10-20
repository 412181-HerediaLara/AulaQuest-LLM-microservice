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

  /** Sin dato del curso o sin IA se evalúa con reglas (D1). Solo con IA explícita
   * se evalúa con modelo.
   * @param mode modo de IA del curso, o null si no se pudo resolver
   * @return {@code MODEL} solo si el curso tiene IA habilitada; si no, {@code RULES} */
  public static EvaluationEngine forCourse(CourseAiMode mode) {
    return mode == CourseAiMode.AI_ENABLED ? MODEL : RULES;
  }
}
