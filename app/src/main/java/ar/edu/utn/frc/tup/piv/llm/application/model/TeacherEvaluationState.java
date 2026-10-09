package ar.edu.utn.frc.tup.piv.llm.application.model;

/** Estado de un intento en el listado docente. */
public enum TeacherEvaluationState {
  /** Con nota publicada. */
  PUBLISHED,
  /** A la espera de un reintento por evaluador caído. */
  DEFERRED,
  /** Reintento en curso. */
  RUNNING,
  /** Sin nota: se agotaron los reintentos. */
  RETRY_EXHAUSTED
}
