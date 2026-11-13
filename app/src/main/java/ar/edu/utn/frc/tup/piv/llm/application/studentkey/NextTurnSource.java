package ar.edu.utn.frc.tup.piv.llm.application.studentkey;

/** Source selected for the next assistant turn. */
public enum NextTurnSource {
  /** Student primary key. */
  STUDENT_PRIMARY,
  /** Student backup key. */
  STUDENT_BACKUP,
  /** Platform key. */
  SYSTEM,
  /** No credential available. */
  NONE
}
