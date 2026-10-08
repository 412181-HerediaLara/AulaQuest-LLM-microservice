package ar.edu.utn.frc.tup.piv.llm.messaging.kafka;

/** El payload guardado en el outbox no es JSON válido: la fila no se puede
 * publicar nunca, a diferencia de un fallo transitorio de Kafka. */
class CorruptPayloadException extends IllegalStateException {

  private static final long serialVersionUID = 1L;

  /** @param message detalle del evento afectado
   * @param cause error de parseo original */
  CorruptPayloadException(String message, Throwable cause) {
    super(message, cause);
  }
}
