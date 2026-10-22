package ar.edu.utn.frc.tup.piv.llm.application.exception;

/** El pedido terminó fallido con un código seguro. */
public final class AuthoringFailedException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  /** Código estable del fallo. */
  private final String code;

  /** @param codeParam código estable del fallo */
  public AuthoringFailedException(String codeParam) {
    super("El pedido de ChangeSet falló");
    this.code = codeParam;
  }

  /** @return código estable del fallo */
  public String code() {
    return code;
  }
}
