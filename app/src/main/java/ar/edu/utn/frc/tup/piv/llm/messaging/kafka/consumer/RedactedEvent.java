package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.regex.Pattern;

/** Lo único que se conserva de un aviso rechazado que puede traer datos de un
 * alumno (US #4993): identificadores, tamaño y huella. Nunca el contenido ni
 * el alumno. Un campo solo se copia si tiene la forma esperada, para que no
 * pueda colarse texto libre por un identificador mal formado. */
final class RedactedEvent {
  /** Forma de un tipo de evento: mayúsculas y guiones bajos. */
  private static final Pattern EVENT_TYPE = Pattern.compile("[A-Z][A-Z_]{0,63}");
  /** Forma canónica de un UUID. */
  private static final Pattern UUID_FORM =
      Pattern.compile("[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}");
  /** Lector del aviso crudo; no comparte configuración con el del servicio. */
  private static final ObjectMapper MAPPER = new ObjectMapper();

  private RedactedEvent() { }

  /** @param key clave recibida, que puede contener texto libre
   * @return la clave si es un UUID canónico, o {@code null} para no persistir texto */
  static String safeKey(String key) {
    return key != null && UUID_FORM.matcher(key).matches() ? key : null;
  }

  /** @param rawValue cuerpo crudo del aviso; puede ser {@code null} o no ser JSON
   * @return JSON con eventId, eventType, attemptId y courseCohortId cuando
   *     vienen bien formados, más el tamaño en bytes y el SHA-256 del aviso */
  static String metadata(String rawValue) {
    String raw = rawValue == null ? "" : rawValue;
    byte[] bytes = raw.getBytes(StandardCharsets.UTF_8);
    ObjectNode metadata = MAPPER.createObjectNode();
    JsonNode envelope = parse(raw);
    copyUuid(metadata, "event_id", envelope.path("event_id"));
    JsonNode eventType = envelope.path("event_type");
    if (eventType.isTextual() && EVENT_TYPE.matcher(eventType.asText()).matches()) {
      metadata.put("event_type", eventType.asText());
    }
    copyUuid(metadata, "attempt_id", envelope.path("payload").path("attempt_id"));
    copyUuid(metadata, "course_cohort_id", envelope.path("payload").path("course_cohort_id"));
    metadata.put("size_bytes", bytes.length);
    metadata.put("sha256", sha256(bytes));
    return metadata.toString();
  }

  private static JsonNode parse(String raw) {
    try {
      JsonNode node = MAPPER.readTree(raw);
      return node == null ? MAPPER.createObjectNode() : node;
    } catch (JsonProcessingException malformed) {
      return MAPPER.createObjectNode();
    }
  }

  // Lo que no tiene forma de UUID no se copia: podría ser texto libre.
  private static void copyUuid(ObjectNode metadata, String field, JsonNode value) {
    if (value.isTextual() && UUID_FORM.matcher(value.asText()).matches()) {
      metadata.put(field, value.asText().toLowerCase(Locale.ROOT));
    }
  }

  private static String sha256(byte[] bytes) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 no disponible", e);
    }
  }
}
