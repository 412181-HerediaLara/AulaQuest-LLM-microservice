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

  /** Motivo tipado del rechazo de un envelope, con cardinalidad cerrada para
   * poder contabilizarlo por causa. El orden replica el orden de validación. */
  enum Rejection {
    /** {@code event_id} ausente o no es un UUID. */
    EVENT_ID("event_id"),
    /** {@code event_version} ausente o distinto de 1. */
    EVENT_VERSION("event_version"),
    /** {@code timestamp} ausente o no es texto ISO-8601 UTC. */
    TIMESTAMP("timestamp"),
    /** {@code producer} ausente o fuera del formato de plataforma. */
    PRODUCER("producer"),
    /** header {@code traceparent} ausente o no es un W3C Trace Context válido. */
    TRACEPARENT("traceparent"),
    /** header {@code X-Request-Id} ausente, vacío o con caracteres no admitidos. */
    REQUEST_ID("request_id");

    /** Valor estable del motivo, apto como etiqueta Prometheus. */
    private final String label;

    /** @param tagValue valor cerrado de la etiqueta */
    Rejection(String tagValue) {
      this.label = tagValue;
    }

    /** @return el valor cerrado del motivo */
    String tag() {
      return label;
    }
  }

  /** @param envelope envelope del evento
   * @param eventId eventId ya parseado, o null
   * @param traceparent header W3C recibido
   * @param requestId header X-Request-Id recibido
   * @return el motivo de rechazo a dead-letter, o null si cumple el contrato */
  static String rejection(JsonNode envelope, UUID eventId, String traceparent, String requestId) {
    Rejection reason = rejectionReason(envelope, eventId, traceparent, requestId);
    return reason == null ? null : rejectionMessage(envelope, reason);
  }

  /** Como {@link #rejection}, pero devuelve el motivo tipado del rechazo.
   * @param envelope envelope del evento
   * @param eventId eventId ya parseado, o null
   * @param traceparent header W3C recibido
   * @param requestId header X-Request-Id recibido
   * @return el motivo tipado, o null si cumple el contrato */
  static Rejection rejectionReason(
      JsonNode envelope, UUID eventId, String traceparent, String requestId) {
    if (eventId == null) {
      return Rejection.EVENT_ID;
    }
    if (!hasValidEventVersion(envelope)) {
      return Rejection.EVENT_VERSION;
    }
    if (!hasValidTimestamp(envelope)) {
      return Rejection.TIMESTAMP;
    }
    if (!PRODUCER.matcher(envelope.path("producer").asText("")).matches()) {
      return Rejection.PRODUCER;
    }
    if (!TraceContext.isValidTraceparent(traceparent)) {
      return Rejection.TRACEPARENT;
    }
    if (!TraceContext.isValidRequestId(requestId)) {
      return Rejection.REQUEST_ID;
    }
    return null;
  }

  /** @param envelope envelope del evento (distingue event_id ausente de inválido)
   * @param reason motivo tipado del rechazo
   * @return el mensaje de dead-letter, estable y sin datos sensibles */
  static String rejectionMessage(JsonNode envelope, Rejection reason) {
    return switch (reason) {
      case EVENT_ID ->
          hasText(envelope.get("event_id"))
              ? "event_id no es un UUID válido"
              : "Evento sin event_id";
      case EVENT_VERSION -> "event_version ausente o distinto de 1";
      case TIMESTAMP -> "timestamp ausente o no es texto ISO-8601 UTC";
      case PRODUCER -> "producer ausente o no sigue tema-XX-service-name";
      case TRACEPARENT -> "header traceparent ausente o no es un W3C Trace Context válido";
      case REQUEST_ID -> "header X-Request-Id ausente, vacío o de más de "
          + TraceContext.MAX_REQUEST_ID_LENGTH
          + " caracteres, o con caracteres de control o separadores de línea";
    };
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

  // Un evento con la organización en un solo lado sigue igual en cualquier modo
  // multi-org: la presencia y validez del tenant las decide EventCourseOwnership.
  /** Rechaza solo si header y envelope traen organization_id y no coinciden.
   * @param envelope evento parseado
   * @param header header organization_id crudo, String o bytes UTF-8
   * @return un motivo fijo y sin datos sensibles, o null */
  static String organizationRejection(JsonNode envelope, Object header) {
    JsonNode organization = envelope == null ? null : envelope.get(EventEnvelope.ORGANIZATION_FIELD);
    String transported = textHeader(header);
    if (organization == null || organization.isNull()
        || transported == null || transported.isBlank()) {
      return null;
    }
    UUID owner = organization.isTextual() ? uuidOrNull(organization.asText()) : null;
    return owner != null && owner.equals(uuidOrNull(transported))
        ? null
        : "organization_id contradictorio entre header y envelope";
  }

  /** @param text texto candidato
   * @return el UUID sin espacios alrededor, o null si no es un UUID */
  private static UUID uuidOrNull(String text) {
    try {
      return UUID.fromString(text.trim());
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
