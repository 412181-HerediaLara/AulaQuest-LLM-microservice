package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import java.util.Optional;

/** Modo de IA de un curso/cohorte: decide si el servicio puede gastar en IA. */
public enum CourseAiMode {
  /** El curso usa IA: el camino con IA puede consumir. */
  AI_ENABLED,
  /** El curso no usa IA: no se llama a ningún modelo ni a embeddings. */
  NO_AI,
  /** No hay dato del curso (Courses no respondió o no informó el valor). */
  UNKNOWN;

  /** @param aiEnabled indicador {@code ai_enabled} del curso, o vacío
   * @return {@code AI_ENABLED} o {@code NO_AI} según el dato y
   *     {@code UNKNOWN} sin dato */
  public static CourseAiMode fromEnabled(Optional<Boolean> aiEnabled) {
    if (aiEnabled == null || aiEnabled.isEmpty()) {
      return UNKNOWN;
    }
    return aiEnabled.get() ? AI_ENABLED : NO_AI;
  }

  /** @return true solo si el curso usa IA de forma explícita */
  public boolean allowsAiSpend() {
    return this == AI_ENABLED;
  }
}
