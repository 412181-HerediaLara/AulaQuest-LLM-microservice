package ar.edu.utn.frc.tup.piv.llm.provider.spi;

/** Error de un proveedor LLM externo, con un código estable para clasificar
 * la falla. */
public final class ProviderException extends RuntimeException {
  /** Serial version de esta excepción. */
  private static final long serialVersionUID = 1L;
  /** Código estable de la causa (p.ej. "TIMEOUT"), no el mensaje humano. */
  private final String errorCode;

  /** @param codeParam código estable de la falla
   * @param message descripción humana del error */
  public ProviderException(String codeParam, String message) {
    super(message);
    this.errorCode = codeParam;
  }

  /** @param codeParam código estable de la falla
   * @param message descripción humana del error
   * @param cause causa original de la excepción */
  public ProviderException(String codeParam, String message, Throwable cause) {
    super(message, cause);
    this.errorCode = codeParam;
  }

  /** @return el código estable de la falla */
  public String code() {
    return errorCode;
  }
}
