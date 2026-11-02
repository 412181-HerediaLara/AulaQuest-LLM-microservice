package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.EventEnvelope;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.UUID;
import java.util.regex.Pattern;

/** Contrato del envelope de {@code ATTEMPT_CLOSED} y de sus headers de
 * correlación. Puro y sin estado. */
final class AttemptClosedEnvelope {

  /** Forma de {@code producer} exigida por contratos-kafka §2. */
  private static final Pattern PRODUCER =
      Pattern.compile("^tema-\\d{2}-[a-z0-9]+(?:-[a-z0-9]+)*$");

  private AttemptClosedEnvelope() { }

  /** Exige event_id, versión, timestamp UTC, producer y headers válidos.
   * @param envelope envelope del evento recibido
   * @param eventId eventId ya parseado, o null si falta o no es UUID
   * @param traceparent header traceparent recibido
   * @param requestId header X-Request-Id recibido
   * @return el motivo del rechazo, o null si cumple el contrato */
  static Rejected rejection(
      JsonNode envelope, UUID eventId, String traceparent, String requestId) {
    if (eventId == null) {
      return new Rejected(
          AttemptClosedRejection.INVALID_EVENT_ID,
          hasText(envelope.get("event_id"))
              ? "event_id no es un UUID válido"
              : "Evento sin event_id");
    }
    if (!hasValidEventVersion(envelope)) {
      return new Rejected(
          AttemptClosedRejection.INVALID_EVENT_VERSION, "event_version ausente o distinto de 1");
    }
    if (!hasValidTimestamp(envelope)) {
      return new Rejected(
          AttemptClosedRejection.INVALID_TIMESTAMP, "timestamp ausente o no es texto ISO-8601 UTC");
    }
    if (!PRODUCER.matcher(envelope.path("producer").asText("")).matches()) {
      return new Rejected(
          AttemptClosedRejection.INVALID_PRODUCER,
          "producer ausente o no sigue tema-XX-service-name");
    }
    if (!TraceContext.isValidTraceparent(traceparent)) {
      return new Rejected(
          AttemptClosedRejection.INVALID_TRACEPARENT,
          "header traceparent ausente o no es un W3C Trace Context válido");
    }
    if (!TraceContext.isValidRequestId(requestId)) {
      return new Rejected(
          AttemptClosedRejection.INVALID_REQUEST_ID,
          "header X-Request-Id ausente, vacío o de más de "
              + TraceContext.MAX_REQUEST_ID_LENGTH
              + " caracteres, o con caracteres de control o separadores de línea");
    }
    return null;
  }

  /** @param envelope envelope del evento recibido
   * @return el eventId, o null si falta o no es un UUID */
  static UUID eventId(JsonNode envelope) {
    JsonNode node = envelope.get("event_id");
    if (!hasText(node)) {
      return null;
    }
    try {
      return UUID.fromString(node.asText());
    } catch (IllegalArgumentException notUuid) {
      return null;
    }
  }

  private static boolean hasText(JsonNode node) {
    return node != null && !node.isNull() && !node.asText().isBlank();
  }

  /** @param envelope envelope del evento recibido
   * @return true si {@code timestamp} es texto ISO-8601 en UTC ({@code ...Z});
   * un número (Instant serializado por defecto) no se acepta */
  private static boolean hasValidTimestamp(JsonNode envelope) {
    JsonNode timestamp = envelope.path("timestamp");
    if (!timestamp.isTextual() || !timestamp.asText().endsWith("Z")) {
      return false;
    }
    try {
      return Instant.parse(timestamp.asText()) != null;
    } catch (DateTimeParseException notIso) {
      return false;
    }
  }

  /** @param envelope envelope del evento recibido
   * @return true si {@code eventVersion} es el entero JSON vigente (1) */
  private static boolean hasValidEventVersion(JsonNode envelope) {
    JsonNode version = envelope.path("event_version");
    return version.isIntegralNumber() && version.asLong() == EventEnvelope.CURRENT_VERSION;
  }

  /** Motivo de un rechazo del envelope o de sus headers.
   * @param code código estable que viaja en ATTEMPT_CLOSED_REJECTED
   * @param deadLetterReason texto que se guarda en event_dead_letter */
  record Rejected(AttemptClosedRejection code, String deadLetterReason) { }
}
