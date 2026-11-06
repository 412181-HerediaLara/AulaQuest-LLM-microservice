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
  /** Sanitized, bounded excerpt of the provider error body, or {@code null}.
   * Built only by {@link ProviderErrorExcerpt}; never the raw body. */
  private final String providerDiagnostic;

  /** @param codeParam código estable de la falla
   * @param message descripción humana del error */
  public ProviderException(String codeParam, String message) {
    super(message);
    this.errorCode = codeParam;
    this.failure = ProviderFailure.UNKNOWN;
    this.providerDiagnostic = null;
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
    this(codeParam, message, cause, failureParam, null);
  }

  /** @param codeParam legacy code used by existing consumers
   * @param message controlled adapter message
   * @param cause internal technical cause; its message is never published
   * @param failureParam verified category and safe metadata
   * @param diagnosticParam excerpt already sanitized by {@link
   * ProviderErrorExcerpt}, or {@code null} */
  public ProviderException(String codeParam, String message, Throwable cause, ProviderFailure failureParam,
      String diagnosticParam) {
    super(message, cause);
    this.errorCode = codeParam;
    this.failure = java.util.Objects.requireNonNull(failureParam, "failure");
    this.providerDiagnostic = ProviderErrorExcerpt.bounded(diagnosticParam);
  }

  /** @return categoría observada, o UNKNOWN para errores legacy */
  public ProviderFailureCategory category() {
    return failure.category();
  }

  /** @return metadata segura; no incluye la causa técnica ni mensajes */
  public ProviderFailure metadata() {
    return failure;
  }

  /** @return sanitized, bounded provider error excerpt, or {@code null} when
   * none was kept */
  public String diagnostic() {
    return providerDiagnostic;
  }

  /** Walks the cause chain (cycle safe) looking for a kept provider diagnostic.
   * @param failure any failure
   * @return the first diagnostic found, or {@code null} */
  public static String diagnosticOf(Throwable failure) {
    var visited = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<Throwable, Boolean>());
    for (Throwable cause = failure; cause != null && visited.add(cause); cause = cause.getCause()) {
      if (cause instanceof ProviderException provider && provider.diagnostic() != null) {
        return provider.diagnostic();
      }
    }
    return null;
  }

  /** @return el código estable de la falla */
  public String code() {
    return errorCode;
  }
}
