package ar.edu.utn.frc.tup.piv.llm.domain.policy;

/** Modo de una función de IA en una organización (decisión 1 del plan). */
public enum FunctionMode {
  /** Sirve la key de la organización; la del docente tiene prioridad. */
  ORGANIZATION,
  /** Solo sirve la key del docente; sin ella, el respaldo si existe. */
  TEACHER_KEY_ONLY,
  /** Función apagada, ni siquiera con key personal. */
  OFF;

  /** El cambio a ORGANIZATION rige ya; los demás llevan fecha (decisión 7).
   * @return si un cambio hacia este modo rige sin esperar */
  public boolean takesEffectImmediately() {
    return this == ORGANIZATION;
  }
}
