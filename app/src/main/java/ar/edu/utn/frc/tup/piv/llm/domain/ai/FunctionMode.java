package ar.edu.utn.frc.tup.piv.llm.domain.ai;

/** Organization policy for a configurable AI function. */
public enum FunctionMode {
  /** Follows the organization credentials and settings. */
  ORGANIZATION,
  /** Only calls made with a teacher-owned key are accepted. */
  TEACHER_KEY_ONLY,
  /** The function is switched off. */
  OFF
}
