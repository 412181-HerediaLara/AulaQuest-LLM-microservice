package ar.edu.utn.frc.tup.piv.llm.domain.generator;

/**
 * Lanzada al intentar aprobar un borrador sin ninguna pregunta aprobada.
 * El dominio no conoce el catálogo de errores: la capa de aplicación la
 * traduce a su código.
 */
public class NoApprovedQuestionsException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  /** Crea la excepción con el detalle histórico. */
  public NoApprovedQuestionsException() {
    super("Debe haber al menos una pregunta aprobada");
  }
}
