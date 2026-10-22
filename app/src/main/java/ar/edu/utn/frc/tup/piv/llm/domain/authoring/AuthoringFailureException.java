package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

/** Fallo clasificado de la generación de un ChangeSet.
 * @param code código estable
 * @param detailSafe detalle sin secretos
 * @param retryable si el worker puede reintentar el trabajo */
public final class AuthoringFailureException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  /** Código estable del fallo. */
  private final String code;
  /** Detalle seguro para el cliente. */
  private final String detailSafe;
  /** Si el fallo es transitorio. */
  private final boolean retryable;

  /**
   * @param codeParam código estable
   * @param detailSafeParam detalle seguro
   * @param retryableParam si se puede reintentar
   */
  public AuthoringFailureException(String codeParam, String detailSafeParam, boolean retryableParam) {
    super(detailSafeParam);
    this.code = codeParam;
    this.detailSafe = detailSafeParam;
    this.retryable = retryableParam;
  }

  /** @return código estable del fallo */
  public String code() {
    return code;
  }

  /** @return detalle seguro para el cliente */
  public String detailSafe() {
    return detailSafe;
  }

  /** @return si el worker puede reintentar el trabajo */
  public boolean retryable() {
    return retryable;
  }
}
