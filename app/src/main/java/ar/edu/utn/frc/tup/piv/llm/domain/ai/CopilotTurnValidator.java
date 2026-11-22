package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/** Forma de un turno del copiloto de calibración. El parche completo se
 * valida después, en su propio caso de uso. */
final class CopilotTurnValidator {
  /** Parser compartido del JSON del proveedor. */
  private static final ObjectMapper JSON = new ObjectMapper();

  private CopilotTurnValidator() { }

  // Turno del copiloto: objeto JSON con "message" (texto), "patch" y
  // "quick_options" (arreglos) y "stage_suggestion" (texto o null). El parche
  // completo se valida después, en su propio caso de uso; acá solo la forma.
  static void validate(String text) {
    if (text == null || text.isBlank()) {
      throw new InvalidModelResponseException("La respuesta del modelo llegó vacía");
    }
    JsonNode root;
    try {
      root = JSON.readTree(text);
    } catch (JsonProcessingException malformed) {
      throw new InvalidModelResponseException("La respuesta del copiloto no es JSON válido", malformed);
    }
    if (root == null || !root.isObject()) {
      throw new InvalidModelResponseException("La respuesta del copiloto debe ser un objeto JSON");
    }
    if (!root.path("message").isTextual()) {
      throw new InvalidModelResponseException("La respuesta del copiloto no trae \"message\" de texto");
    }
    if (!root.path("patch").isArray() || !root.path("quick_options").isArray()) {
      throw new InvalidModelResponseException(
          "La respuesta del copiloto debe traer \"patch\" y \"quick_options\" como arreglos");
    }
    JsonNode stage = root.get("stage_suggestion");
    if (stage != null && !stage.isNull() && !stage.isTextual()) {
      throw new InvalidModelResponseException(
          "\"stage_suggestion\" debe ser texto o null");
    }
  }
}
