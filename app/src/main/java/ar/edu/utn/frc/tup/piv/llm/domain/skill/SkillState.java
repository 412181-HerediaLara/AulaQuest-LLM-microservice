package ar.edu.utn.frc.tup.piv.llm.domain.skill;

/** Lifecycle states of an immutable skill version. */
public enum SkillState {
  /** A version may be selected for new work. */
  AVAILABLE,
  /** A version is undergoing a security or editorial review. */
  UNDER_REVIEW,
  /** A version is retained for history and cannot be newly selected. */
  ARCHIVED,
  /** A version is temporarily blocked for new work. */
  SUSPENDED,
  /** A version is permanently disabled. */
  DISABLED,
  /** A version failed security validation. */
  SECURITY_FAILED
}
