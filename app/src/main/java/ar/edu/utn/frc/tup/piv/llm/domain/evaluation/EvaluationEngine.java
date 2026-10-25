package ar.edu.utn.frc.tup.piv.llm.domain.evaluation;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;

/** Motor con el que se evalúa un intento. Lo decide el modo de IA que
 * informa Cursos y no hay respaldo entre motores: si el elegido falla, el
 * intento espera, nunca pasa al otro. */
public enum EvaluationEngine {
  /** Modelo evaluador, por el AI Gateway. */
  MODEL,
  /** Motor de reglas, sin ningún modelo. */
  RULES,
  /** Ninguno: un curso sin IA no recibe respuesta del evaluador. */
  NONE;

  /** Con IA se evalúa con modelo; sin IA confirmada no se evalúa; sin dato
   * del curso el intento espera estacionado (no se pierden notas).
   * @param mode modo de IA del curso, o null si no se pudo resolver
   * @return {@code MODEL}, {@code NONE} con {@code NO_AI} y si no {@code RULES} */
  public static EvaluationEngine forCourse(CourseAiMode mode) {
    if (mode == CourseAiMode.AI_ENABLED) {
      return MODEL;
    }
    return mode == CourseAiMode.NO_AI ? NONE : RULES;
  }

  /** @return el modo del curso que lleva a este motor; {@code RULES} es sin dato */
  public CourseAiMode courseMode() {
    return switch (this) {
      case MODEL -> CourseAiMode.AI_ENABLED;
      case NONE -> CourseAiMode.NO_AI;
      case RULES -> CourseAiMode.UNKNOWN;
    };
  }
}
