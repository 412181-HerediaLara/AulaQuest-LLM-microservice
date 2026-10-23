package ar.edu.utn.frc.tup.piv.llm.domain.ai;

/** El modelo de IA no pudo atender la llamada: el despliegue o su credencial ya
 * no están disponibles, la función no tiene modelo asignado o el proveedor
 * falló tras los reintentos. Sigue siendo una {@link IllegalStateException}
 * para que los reintentos, las cadenas de respaldo y los degradados del tutor
 * que clasifican por tipo se comporten igual; la API la responde como 503 sin
 * exponer el mensaje, que es solo para el log. */
public class ModelUnavailableException extends IllegalStateException {
  private static final long serialVersionUID = 1L;

  /** @param message detalle interno, nunca se devuelve al cliente */
  public ModelUnavailableException(String message) {
    super(message);
  }

  /** @param message detalle interno, nunca se devuelve al cliente
   * @param cause falla original del proveedor, solo para el log */
  public ModelUnavailableException(String message, Throwable cause) {
    super(message, cause);
  }
}
