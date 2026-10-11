package ar.edu.utn.frc.tup.piv.llm.domain.consumption;

/** Parametro invalido en una consulta de consumo de IA (responde 422). */
public class InvalidConsumptionParameterException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  /** Nombre del parametro invalido, tal como viaja en la consulta. */
  private final String parameterName;

  /** @param parameterParam nombre del parametro invalido
   * @param message que esta mal del valor recibido */
  public InvalidConsumptionParameterException(
      String parameterParam, String message) {
    this(parameterParam, message, null);
  }

  /** @param parameterParam nombre del parametro invalido
   * @param message que esta mal del valor recibido
   * @param cause error que lo origino, o {@code null} */
  public InvalidConsumptionParameterException(
      String parameterParam, String message, Throwable cause) {
    super(message, cause);
    this.parameterName = parameterParam;
  }

  /** @return nombre del parametro invalido */
  public String parameter() {
    return parameterName;
  }
}
