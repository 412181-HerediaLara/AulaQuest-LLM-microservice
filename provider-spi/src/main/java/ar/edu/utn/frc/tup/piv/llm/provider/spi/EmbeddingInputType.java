package ar.edu.utn.frc.tup.piv.llm.provider.spi;

/** Rol del texto a vectorizar: algunos modelos (p. ej. la familia e5) esperan
 * un prefijo distinto para la consulta y para el pasaje indexado. */
public enum EmbeddingInputType {
  /** Pregunta del alumno, vectorizada al momento de buscar. */
  QUERY,
  /** Chunk del material del docente, vectorizado al indexar. */
  DOCUMENT
}
