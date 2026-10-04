package ar.edu.utn.frc.tup.piv.llm.domain.generator;

/**
 * Lanzada al abrir una versión nueva cuando la última sigue en revisión.
 */
public class DraftVersionInReviewException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  /**
   * Crea la excepción con un mensaje descriptivo.
   */
  public DraftVersionInReviewException() {
    super("Ya existe una versión en revisión para este pedido");
  }
}
