package ar.edu.utn.frc.tup.piv.llm.domain.generator;

/** Estado de un pedido de generación; es siempre uno de estos cuatro. */
public enum GenerationStatus {
  /** Esperando que un trabajo lo tome, también entre reintentos. */
  PENDING,
  /** Un trabajo lo está procesando. */
  GENERATING,
  /** Terminó y está listo para revisar. */
  READY,
  /** Agotó los reintentos o no puede resolverse; informa el motivo. */
  FAILED;

  /** @return si el pedido ya no cambia de estado */
  public boolean isTerminal() {
    return this == READY || this == FAILED;
  }
}
