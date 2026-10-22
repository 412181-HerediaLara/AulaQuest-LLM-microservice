package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

/** Operación permitida sobre un archivo del repositorio del desafío. */
public enum AuthoringOperationKind {
  /** Crea un archivo que no estaba en el snapshot. */
  CREATE,
  /** Reemplaza el contenido de un archivo del snapshot. */
  MODIFY,
  /** Borra un archivo del snapshot. */
  DELETE
}
