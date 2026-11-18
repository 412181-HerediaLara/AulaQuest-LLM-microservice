package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.EvaluatorSchemaViolation.Violation;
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
      throw violation(Violation.NO_DIMENSIONS, null, "La rúbrica no define dimensiones a evaluar");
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
      throw violation(Violation.SCORE_INVALID, key,
          "La dimensión '" + key + "' del evaluador debe ser un entero entre 0 y 100");
    }
  }

  private void validateJustifications(JsonNode justifications) {
    if (justifications == null || !justifications.isObject()) {
      throw violation(Violation.JUSTIFICATION_OBJECT_MISSING, null,
          "Falta el objeto 'justification' con una justificación por dimensión");
    }
    for (String key : scoreKeys) {
      JsonNode text = justifications.get(key);
      if (text == null || !text.isTextual() || text.asText().isBlank()) {
        throw violation(Violation.JUSTIFICATION_MISSING, key, "Falta la justificación de '" + key + "'");
      }
      if (text.asText().strip().length() > MAX_JUSTIFICATION_LENGTH) {
        throw violation(Violation.JUSTIFICATION_TOO_LONG, key,
            "La justificación de '" + key + "' supera los 280 caracteres");
      }
    }
    if (justifications.size() != scoreKeys.size()) {
      throw violation(Violation.JUSTIFICATION_EXTRA_KEYS, null,
          "Hay justificaciones de dimensiones que no existen");
    }
  }

  private void validateConfidence(JsonNode confidence) {
    if (confidence == null || !confidence.isNumber()) {
      throw violation(Violation.CONFIDENCE_INVALID, null, "Falta 'confidence' entre 0 y 1");
    }
    BigDecimal value = confidence.decimalValue();
    if (value.compareTo(BigDecimal.ZERO) < 0 || value.compareTo(BigDecimal.ONE) > 0) {
      throw violation(Violation.CONFIDENCE_INVALID, null, "'confidence' debe estar entre 0 y 1");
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
        throw violation(Violation.UNKNOWN_FIELD, null,
            "Campo desconocido '" + field + "' en la respuesta del evaluador");
      }
    }
  }

  private static EvaluatorSchemaViolation violation(
      Violation violation, String dimension, String message) {
    return new EvaluatorSchemaViolation(violation, dimension, message, null);
  }

  private static JsonNode parse(String text) {
    if (text == null || text.isBlank()) {
      throw violation(Violation.EMPTY, null, "La respuesta del evaluador llegó vacía");
    }
    JsonNode node;
    try {
      node = MAPPER.readTree(text);
    } catch (Exception exception) {
      throw new EvaluatorSchemaViolation(Violation.NOT_JSON, null,
          "La respuesta del evaluador no es JSON válido", exception);
    }
    if (!node.isObject()) {
      throw violation(Violation.NOT_OBJECT, null, "La respuesta del evaluador debe ser un objeto JSON");
    }
    return node;
  }
}
