package ar.edu.utn.frc.tup.piv.llm.domain.ai;

/** El circuit breaker del proveedor está abierto: se falla rápido sin llamarlo. */
public class ProviderUnavailableException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  /** @param message detalle del proveedor no disponible */
  public ProviderUnavailableException(String message) {
    super(message);
  }
}
