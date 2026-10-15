package ar.edu.utn.frc.tup.piv.llm.domain.skill;

/** Visibility of a skill artifact. */
public enum SkillVisibility {
  /** Visible to all authorized catalog readers. */
  PUBLIC,
  /** Visible only to its owner or explicitly authorized course readers. */
  PRIVATE;
}
