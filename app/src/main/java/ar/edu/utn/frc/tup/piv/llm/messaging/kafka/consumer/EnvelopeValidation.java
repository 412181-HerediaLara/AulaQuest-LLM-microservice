package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import ar.edu.utn.frc.tup.piv.llm.messaging.kafka.EventEnvelope;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.UUID;
import java.util.regex.Pattern;

/** Validación del envelope de plataforma (contratos-kafka v2 §2) y de los
 * headers de correlación, compartida por los consumidores de llm-service. Pura
 * y sin estado. */
final class EnvelopeValidation {
  /** Forma de {@code producer} exigida por contratos-kafka §2. */
  private static final Pattern PRODUCER = Pattern.compile("^tema-\\d{2}-[a-z0-9]+(?:-[a-z0-9]+)*$");

  private EnvelopeValidation() { }

  /** @param envelope envelope del evento
   * @param eventId eventId ya parseado, o null
   * @param traceparent header W3C recibido
   * @param requestId header X-Request-Id recibido
   * @return el motivo de rechazo a dead-letter, o null si cumple el contrato */
  static String rejection(JsonNode envelope, UUID eventId, String traceparent, String requestId) {
    if (eventId == null) {
      return hasText(envelope.get("event_id"))
          ? "event_id no es un UUID válido"
          : "Evento sin event_id";
    }
    if (!hasValidEventVersion(envelope)) {
      return "event_version ausente o distinto de 1";
    }
    if (!hasValidTimestamp(envelope)) {
      return "timestamp ausente o no es texto ISO-8601 UTC";
    }
    if (!PRODUCER.matcher(envelope.path("producer").asText("")).matches()) {
      return "producer ausente o no sigue tema-XX-service-name";
    }
    if (!TraceContext.isValidTraceparent(traceparent)) {
      return "header traceparent ausente o no es un W3C Trace Context válido";
    }
    if (!TraceContext.isValidRequestId(requestId)) {
      return "header X-Request-Id ausente, vacío o de más de "
          + TraceContext.MAX_REQUEST_ID_LENGTH
          + " caracteres, o con caracteres de control o separadores de línea";
    }
    return null;
  }

  /** @param envelope envelope del evento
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

  /** @param node nodo JSON
   * @return true si el nodo tiene texto no vacío */
  static boolean hasText(JsonNode node) {
    return node != null && !node.isNull() && !node.asText().isBlank();
  }

  /** @param header valor de un header Kafka tal como lo entrega el mapper
   * @return el valor como texto UTF-8, o null */
  static String textHeader(Object header) {
    if (header instanceof byte[] bytes) {
      return new String(bytes, StandardCharsets.UTF_8);
    }
    return header == null ? null : header.toString();
  }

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

  private static boolean hasValidEventVersion(JsonNode envelope) {
    JsonNode version = envelope.path("event_version");
    return version.isIntegralNumber() && version.asLong() == EventEnvelope.CURRENT_VERSION;
  }
}
