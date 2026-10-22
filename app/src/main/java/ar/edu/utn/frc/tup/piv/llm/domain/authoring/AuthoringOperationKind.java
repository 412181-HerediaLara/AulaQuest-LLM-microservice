package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

/** Operation allowed on a file of the challenge repository. */
public enum AuthoringOperationKind {
  /** Creates a file that was not in the snapshot. */
  CREATE,
  /** Replaces the content of a snapshot file. */
  MODIFY,
  /** Deletes a snapshot file. */
  DELETE
}
