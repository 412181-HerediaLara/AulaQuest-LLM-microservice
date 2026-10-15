package ar.edu.utn.frc.tup.piv.llm.application.exception;

/** El almacén de secretos (el Vault) no respondió: la API devuelve 503 sin
 * detalle interno y no deja una credencial a medias (ADR-027 §11). */
public class SecretStoreUnavailableException extends RuntimeException {
  /** Versión de serialización, fija porque la clase no persiste estado. */
  private static final long serialVersionUID = 1L;

  /** @param cause falla del cliente del Vault, solo para el log */
  public SecretStoreUnavailableException(Throwable cause) {
    super("El almacén de claves no responde. No se guardó nada.", cause);
  }
}
