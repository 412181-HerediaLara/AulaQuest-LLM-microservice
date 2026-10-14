package ar.edu.utn.frc.tup.piv.llm.domain.notification;

/** Error definitivo al armar o entregar una notificación (un 4xx del directorio,
 * un destinatario nulo o un contrato inválido): reintentarlo jamás va a
 * prosperar. El handler Kafka lo clasifica como no reintentable, de modo que va
 * directo a dead-letter y no bloquea la partición; los listeners que ya conocen
 * la causa lo rutean explícitamente dentro de su transacción. */
public final class PermanentNotificationException extends RuntimeException {

  /** Serialización estable de la excepción. */
  private static final long serialVersionUID = 1L;

  /** Motivo ciego y estable del descarte. */
  private final String reasonCode;

  /** @param reasonValue motivo ciego y estable del descarte */
  public PermanentNotificationException(String reasonValue) {
    super(reasonValue);
    this.reasonCode = reasonValue;
  }

  /** @param reasonValue motivo ciego y estable del descarte
   * @param cause causa original, que no se expone al cliente */
  public PermanentNotificationException(String reasonValue, Throwable cause) {
    super(reasonValue, cause);
    this.reasonCode = reasonValue;
  }

  /** @return el motivo ciego y estable del descarte */
  public String reason() {
    return reasonCode;
  }
}
