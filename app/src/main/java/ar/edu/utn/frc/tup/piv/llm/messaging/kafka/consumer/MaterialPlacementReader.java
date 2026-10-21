package ar.edu.utn.frc.tup.piv.llm.messaging.kafka.consumer;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialPlacement;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Lector de ubicacion de material desde payloads JSON.
 */
final class MaterialPlacementReader {

  /** Logger de esta clase. */
  private static final Logger LOG =
      LoggerFactory.getLogger(MaterialPlacementReader.class);

  private MaterialPlacementReader() { }

  /**
   * Lee la ubicacion de unidad desde un payload.
   * @param payload nodo JSON raiz
   * @return ubicacion de material resuelta
   */
  static MaterialPlacement read(JsonNode payload) {
    return MaterialPlacement.ofNullable(
        uuidOrNull(payload, "course_section_id"),
        uuidOrNull(payload, "unit_section_id"),
        unitOrderOrNull(payload));
  }

  private static UUID uuidOrNull(JsonNode payload, String field) {
    if (payload == null) {
      return null;
    }
    JsonNode node = payload.get(field);
    if (node == null || node.isNull()) {
      return null;
    }
    String text = node.asText();
    if (isUuid(text)) {
      return UUID.fromString(text);
    }
    LOG.debug("Campo {} no es un UUID válido", field);
    return null;
  }

  private static Integer unitOrderOrNull(JsonNode payload) {
    if (payload == null) {
      return null;
    }
    JsonNode node = payload.isObject() ? payload.get("unit_order") : payload;
    if (node == null || node.isNull()) {
      return null;
    }
    if (node.isIntegralNumber() && node.canConvertToInt()) {
      int value = node.intValue();
      if (value >= 0) {
        return value;
      }
    }
    LOG.debug("Campo unit_order no es un entero >= 0 válido");
    return null;
  }

  private static boolean isUuid(String value) {
    if (value == null || value.isBlank()) {
      return false;
    }
    try {
      UUID.fromString(value);
      return true;
    } catch (IllegalArgumentException notUuid) {
      return false;
    }
  }
}
