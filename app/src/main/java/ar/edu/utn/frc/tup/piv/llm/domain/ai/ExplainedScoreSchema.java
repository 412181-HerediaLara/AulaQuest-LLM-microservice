package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.List;

/** Schema de la nota explicada del evaluador de producción (US #4423): un
 * entero 0-100 por dimensión, una justificación breve por cada una y la
 * confianza 0-1. Si falta algo, la respuesta es inválida (CA2). */
final class ExplainedScoreSchema {
  /** Campo con la justificación de cada dimensión. */
  static final String FIELD_JUSTIFICATION = "justification";
  /** Campo con la confianza del evaluador. */
  static final String FIELD_CONFIDENCE = "confidence";
  /** Largo máximo de una justificación, igual que la columna. */
  static final int MAX_JUSTIFICATION_LENGTH = 280;
  /** Puntaje máximo de una dimensión. */
  private static final int MAX_SCORE = 100;
  /** Parser del JSON del evaluador. */
  private static final ObjectMapper MAPPER = new ObjectMapper();

  /** Claves de dimensión que define la rúbrica. */
  private final List<String> scoreKeys;

  /** @param expectedScoreKeys claves de dimensión que define la rúbrica */
  ExplainedScoreSchema(List<String> expectedScoreKeys) {
    this.scoreKeys = List.copyOf(expectedScoreKeys);
  }

  /** @param text respuesta del evaluador ya normalizada
   * @throws InvalidModelResponseException si no cumple el schema */
  void validate(String text) {
    JsonNode node = parse(text);
    if (scoreKeys.isEmpty()) {
      throw new InvalidModelResponseException("La rúbrica no define dimensiones a evaluar");
    }
    for (String key : scoreKeys) {
      validateScore(key, node.get(key));
    }
    validateJustifications(node.get(FIELD_JUSTIFICATION));
    validateConfidence(node.get(FIELD_CONFIDENCE));
    rejectUnexpectedFields(node);
  }

  private void validateScore(String key, JsonNode value) {
    if (value == null || !value.isIntegralNumber() || value.intValue() < 0
        || value.intValue() > MAX_SCORE) {
      throw new InvalidModelResponseException(
          "La dimensión '" + key + "' del evaluador debe ser un entero entre 0 y 100");
    }
  }

  private void validateJustifications(JsonNode justifications) {
    if (justifications == null || !justifications.isObject()) {
      throw new InvalidModelResponseException(
          "Falta el objeto 'justification' con una justificación por dimensión");
    }
    for (String key : scoreKeys) {
      JsonNode text = justifications.get(key);
      if (text == null || !text.isTextual() || text.asText().isBlank()) {
        throw new InvalidModelResponseException("Falta la justificación de '" + key + "'");
      }
      if (text.asText().strip().length() > MAX_JUSTIFICATION_LENGTH) {
        throw new InvalidModelResponseException(
            "La justificación de '" + key + "' supera los 280 caracteres");
      }
    }
    if (justifications.size() != scoreKeys.size()) {
      throw new InvalidModelResponseException("Hay justificaciones de dimensiones que no existen");
    }
  }

  private void validateConfidence(JsonNode confidence) {
    if (confidence == null || !confidence.isNumber()) {
      throw new InvalidModelResponseException("Falta 'confidence' entre 0 y 1");
    }
    BigDecimal value = confidence.decimalValue();
    if (value.compareTo(BigDecimal.ZERO) < 0 || value.compareTo(BigDecimal.ONE) > 0) {
      throw new InvalidModelResponseException("'confidence' debe estar entre 0 y 1");
    }
  }

  private void rejectUnexpectedFields(JsonNode node) {
    var fields = node.fieldNames();
    while (fields.hasNext()) {
      String field = fields.next();
      boolean known = scoreKeys.contains(field)
          || FIELD_JUSTIFICATION.equals(field)
          || FIELD_CONFIDENCE.equals(field);
      if (!known) {
        throw new InvalidModelResponseException(
            "Campo desconocido '" + field + "' en la respuesta del evaluador");
      }
    }
  }

  private static JsonNode parse(String text) {
    if (text == null || text.isBlank()) {
      throw new InvalidModelResponseException("La respuesta del evaluador llegó vacía");
    }
    JsonNode node;
    try {
      node = MAPPER.readTree(text);
    } catch (Exception exception) {
      throw new InvalidModelResponseException(
          "La respuesta del evaluador no es JSON válido", exception);
    }
    if (!node.isObject()) {
      throw new InvalidModelResponseException("La respuesta del evaluador debe ser un objeto JSON");
    }
    return node;
  }
}
