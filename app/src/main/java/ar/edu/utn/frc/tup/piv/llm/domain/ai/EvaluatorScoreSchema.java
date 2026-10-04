package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;

/** Schema del JSON de puntajes del evaluador: un entero 0-100 por cada
 * dimensión de la rúbrica, y nada más que {@code justification} y
 * {@code confidence} como campos opcionales. */
final class EvaluatorScoreSchema {
  /** Clave opcional para justificación del evaluador. */
  private static final String FIELD_JUSTIFICATION = "justification";
  /** Clave opcional para nivel de confianza del evaluador. */
  private static final String FIELD_CONFIDENCE = "confidence";
  /** Score mínimo válido. */
  private static final int MIN_SCORE = 0;
  /** Score máximo válido para cada dimensión de la rúbrica. */
  private static final int MAX_SCORE = 100;
  /** Usado para parsear el JSON de score del evaluador. */
  private static final ObjectMapper MAPPER = new ObjectMapper();

  /** Dimensiones de score que exige la rúbrica. */
  private final List<String> scoreKeys;

  /** @param expectedScoreKeys claves de dimensión que define la rúbrica */
  EvaluatorScoreSchema(List<String> expectedScoreKeys) {
    this.scoreKeys = List.copyOf(expectedScoreKeys);
  }

  /** @param text respuesta del evaluador ya normalizada
   * @throws InvalidModelResponseException si no cumple el schema */
  void validate(String text) {
    JsonNode node = parse(text);
    if (!node.isObject()) {
      throw new InvalidModelResponseException("La respuesta del evaluador debe ser un objeto JSON");
    }
    if (scoreKeys.isEmpty()) {
      throw new InvalidModelResponseException("La rúbrica no define dimensiones a evaluar");
    }
    validateRequiredDimensionScores(node);
    validateOptionalAndUnexpectedFields(node);
  }

  private void validateRequiredDimensionScores(JsonNode node) {
    for (String key : scoreKeys) {
      JsonNode value = node.get(key);
      if (value == null
          || !value.isIntegralNumber()
          || value.intValue() < MIN_SCORE
          || value.intValue() > MAX_SCORE) {
        throw new InvalidModelResponseException(
            "La dimensión '" + key + "' del evaluador debe ser un entero entre 0 y 100");
      }
    }
  }

  private void validateOptionalAndUnexpectedFields(JsonNode node) {
    var fieldNames = node.fieldNames();
    while (fieldNames.hasNext()) {
      String field = fieldNames.next();
      if (scoreKeys.contains(field)) {
        continue;
      }
      if (FIELD_JUSTIFICATION.equals(field)) {
        validateJustification(node.get(field));
      } else if (FIELD_CONFIDENCE.equals(field)) {
        validateConfidence(node.get(field));
      } else {
        throw new InvalidModelResponseException(
            "Campo desconocido '" + field + "' en la respuesta del evaluador");
      }
    }
  }

  private void validateJustification(JsonNode node) {
    if (node != null && !node.isNull() && !node.isObject()) {
      throw new InvalidModelResponseException(
          "El campo opcional 'justification' debe ser un objeto JSON o nulo");
    }
  }

  private void validateConfidence(JsonNode node) {
    if (node != null && !node.isNull()) {
      boolean valid =
          node.isIntegralNumber() && node.intValue() >= MIN_SCORE && node.intValue() <= MAX_SCORE;
      if (!valid) {
        throw new InvalidModelResponseException(
            "El campo opcional 'confidence' debe ser un entero entre 0 y 100 o nulo");
      }
    }
  }

  private JsonNode parse(String text) {
    if (text == null || text.isBlank()) {
      throw new InvalidModelResponseException("La respuesta del evaluador llegó vacía");
    }
    try {
      return MAPPER.readTree(text);
    } catch (Exception exception) {
      throw new InvalidModelResponseException(
          "La respuesta del evaluador no es JSON válido", exception);
    }
  }
}
