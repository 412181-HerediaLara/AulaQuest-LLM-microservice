package ar.edu.utn.frc.tup.piv.llm.domain.generator;

/** El material no alcanza para las preguntas pedidas; no se inventan. */
public final class InsufficientMaterialException extends RuntimeException {

  private static final long serialVersionUID = 1L;

  /** Fragmentos que necesita el pedido. */
  private final int requiredCount;
  /** Fragmentos utilizables en el material elegido. */
  private final int availableCount;

  /**
   * Crea la excepción con el faltante.
   *
   * @param required fragmentos que necesita el pedido
   * @param available fragmentos utilizables
   */
  public InsufficientMaterialException(int required, int available) {
    super(
        "Falta respaldo en el material: el pedido necesita "
            + required
            + " fragmentos distintos y hay "
            + available
            + " utilizables");
    this.requiredCount = required;
    this.availableCount = available;
  }

  /** @return fragmentos que necesita el pedido */
  public int required() {
    return requiredCount;
  }

  /** @return fragmentos utilizables */
  public int available() {
    return availableCount;
  }
}
