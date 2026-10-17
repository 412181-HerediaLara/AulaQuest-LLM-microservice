package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

/** Motivo estable por el que se rechaza un {@code ATTEMPT_CLOSED}: su nombre
 * es el {@code reason_code} de {@code ATTEMPT_CLOSED_REJECTED}. El texto es
 * fijo y nunca cita el mensaje recibido. */
public enum AttemptClosedRejection {
  /** El cuerpo no es JSON. */
  MALFORMED_JSON("El mensaje no es JSON válido."),
  /** Falta event_id o no es un UUID. */
  INVALID_EVENT_ID("event_id ausente o no es un UUID válido."),
  /** event_version ausente o distinto de 1. */
  INVALID_EVENT_VERSION("event_version ausente o distinto de 1."),
  /** timestamp ausente o fuera de ISO-8601 UTC. */
  INVALID_TIMESTAMP("timestamp ausente o no es texto ISO-8601 UTC."),
  /** producer fuera de tema-XX-service-name. */
  INVALID_PRODUCER("producer ausente o no sigue tema-XX-service-name."),
  /** Header traceparent ausente o inválido. */
  INVALID_TRACEPARENT("Header traceparent ausente o no es un W3C Trace Context válido."),
  /** Header X-Request-Id ausente o inválido. */
  INVALID_REQUEST_ID(
      "Header X-Request-Id ausente, vacío, de más de 200 caracteres o con caracteres de control."),
  /** El payload no trae los campos obligatorios válidos. */
  INVALID_PAYLOAD("payload sin attempt_id, course_cohort_id, learner_id o transcript válidos."),
  /** El desafío del intento no tiene calibración asignada. */
  CALIBRATION_NOT_ASSIGNED("El desafío del intento no tiene calibración asignada.");

  /** Texto legible que viaja en {@code reason}. */
  private final String text;

  AttemptClosedRejection(String textParam) {
    this.text = textParam;
  }

  /** @return el texto legible y fijo del motivo */
  public String reason() {
    return text;
  }
}
