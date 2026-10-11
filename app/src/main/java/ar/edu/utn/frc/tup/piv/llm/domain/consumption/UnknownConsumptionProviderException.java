package ar.edu.utn.frc.tup.piv.llm.domain.consumption;

/** El proveedor no tiene uso ni despliegue conocido (responde 404). */
public class UnknownConsumptionProviderException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  /** @param providerKey proveedor recibido, que no se conoce */
  public UnknownConsumptionProviderException(String providerKey) {
    super("El proveedor '" + providerKey + "' no existe");
  }
}
