package ar.edu.utn.frc.tup.piv.llm.domain.ai;

/** Modo de IA de un curso/cohorte: decide si se puede gastar en IA. */
public enum CourseAiMode {
  /** El curso usa IA: el camino con IA puede consumir. */
  AI_ENABLED,
  /** El curso no usa IA: no se llama a ningún modelo ni a embeddings. */
  NO_AI,
  /** No hay dato del curso (Courses no respondió o no informó el valor). */
  UNKNOWN;

  /** @return true solo si el curso usa IA de forma explícita */
  public boolean allowsAiSpend() {
    return this == AI_ENABLED;
  }
}
