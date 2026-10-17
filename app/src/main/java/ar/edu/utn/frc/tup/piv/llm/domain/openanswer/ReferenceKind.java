package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

/** De dónde salió el material contra el que se corrige una respuesta. */
public enum ReferenceKind {
  /** El fragmento que respaldó la pregunta en el borrador del generador. */
  GENERATOR_SOURCE,
  /** Una búsqueda en el material con el enunciado de la pregunta. */
  STATEMENT_SEARCH,
  /** No hay material que respalde la pregunta. */
  NONE
}
