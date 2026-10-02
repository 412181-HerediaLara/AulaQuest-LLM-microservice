package ar.edu.utn.frc.tup.piv.llm.provider.spi;

/** Error de un proveedor LLM externo, con un código estable para clasificar
 * la falla. */
public final class ProviderException extends RuntimeException {
  /** Serial version de esta excepción. */
  private static final long serialVersionUID = 1L;
  /** Código estable de la causa (p.ej. "TIMEOUT"), no el mensaje humano. */
  private final String errorCode;
  /** Categoría y metadata segura, independientes del código legacy. */
  private final ProviderFailure failure;

  /** @param codeParam código estable de la falla
   * @param message descripción humana del error */
  public ProviderException(String codeParam, String message) {
    super(message);
    this.errorCode = codeParam;
    this.failure = ProviderFailure.UNKNOWN;
  }

  /** @param codeParam código estable de la falla
   * @param message descripción humana del error
   * @param cause causa original de la excepción */
  public ProviderException(String codeParam, String message, Throwable cause) {
    this(codeParam, message, cause, ProviderFailure.UNKNOWN);
  }

  /** @param codeParam código legacy que utilizan los consumidores actuales
   * @param message mensaje controlado del adapter
   * @param cause causa técnica interna; no publicar su mensaje
   * @param failureParam categoría y metadata segura comprobadas */
  public ProviderException(String codeParam, String message, Throwable cause, ProviderFailure failureParam) {
    super(message, cause);
    this.errorCode = codeParam;
    this.failure = java.util.Objects.requireNonNull(failureParam, "failure");
  }

  /** @return categoría observada, o UNKNOWN para errores legacy */
  public ProviderFailureCategory category() {
    return failure.category();
  }

  /** @return metadata segura; no incluye la causa técnica ni mensajes */
  public ProviderFailure metadata() {
    return failure;
  }

  /** @return el código estable de la falla */
  public String code() {
    return errorCode;
  }
}
