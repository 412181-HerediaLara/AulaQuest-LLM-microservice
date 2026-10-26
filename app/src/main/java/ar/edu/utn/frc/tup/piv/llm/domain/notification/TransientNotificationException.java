package ar.edu.utn.frc.tup.piv.llm.domain.notification;

/** Error transitorio de red o base de datos al armar o entregar una
 * notificación (timeout o 5xx del directorio): reintentable sin tope hasta que
 * la dependencia se recupere. El handler Kafka lo clasifica con backoff
 * ilimitado, de modo que la partición espera la recuperación en vez de
 * descartar el evento. */
public final class TransientNotificationException extends RuntimeException {

  /** Serialización estable de la excepción. */
  private static final long serialVersionUID = 1L;

  /** Motivo ciego y estable del fallo. */
  private final String reasonCode;

  /** @param reasonValue motivo ciego y estable del fallo
   * @param cause causa original, que no se expone al cliente */
  public TransientNotificationException(String reasonValue, Throwable cause) {
    super(reasonValue, cause);
    this.reasonCode = reasonValue;
  }

  /** @return el motivo ciego y estable del fallo */
  public String reason() {
    return reasonCode;
  }
}
