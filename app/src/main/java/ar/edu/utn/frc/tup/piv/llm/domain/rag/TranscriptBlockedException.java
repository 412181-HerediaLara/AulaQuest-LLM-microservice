package ar.edu.utn.frc.tup.piv.llm.domain.rag;

/** El proveedor de subtítulos bloqueó o limitó la petición (cuerpo vacío o 204,
 * 429, PO Token). Es un fallo <b>transitorio</b>: se reintenta con backoff y no
 * debe ir directo a la Dead-Letter Queue. A diferencia de
 * {@link TranscriptNotFoundException}, no significa que el video carezca de
 * subtítulos. HU 4477. */
public class TranscriptBlockedException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  /** @param reason motivo cerrado, sin URL ni cuerpo de la respuesta */
  public TranscriptBlockedException(String reason) {
    super("El proveedor de subtítulos no devolvió la transcripción: " + reason);
  }

  /** @param reason motivo cerrado, sin URL ni cuerpo de la respuesta
   * @param cause causa original del fallo */
  public TranscriptBlockedException(String reason, Throwable cause) {
    super("El proveedor de subtítulos no devolvió la transcripción: " + reason, cause);
  }
}
