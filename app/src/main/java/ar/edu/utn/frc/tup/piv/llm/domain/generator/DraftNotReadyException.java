package ar.edu.utn.frc.tup.piv.llm.domain.generator;

/**
 * Lanzada al consultar el borrador de un pedido que todavía no está READY.
 */
public class DraftNotReadyException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  /**
   * Crea la excepción con un mensaje descriptivo.
   */
  public DraftNotReadyException() {
    super("El pedido de generación aún no está listo para revisar");
  }
}
