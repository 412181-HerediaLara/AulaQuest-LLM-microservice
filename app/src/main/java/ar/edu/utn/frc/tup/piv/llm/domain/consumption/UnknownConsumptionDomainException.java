package ar.edu.utn.frc.tup.piv.llm.domain.consumption;

/** El dominio consultado no pertenece a la lista cerrada (responde 404). */
public class UnknownConsumptionDomainException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  /** @param domain valor recibido, que no es un dominio conocido
   * @param cause error que lo origino */
  public UnknownConsumptionDomainException(String domain, Throwable cause) {
    super("El dominio de IA '" + domain + "' no existe", cause);
  }
}
