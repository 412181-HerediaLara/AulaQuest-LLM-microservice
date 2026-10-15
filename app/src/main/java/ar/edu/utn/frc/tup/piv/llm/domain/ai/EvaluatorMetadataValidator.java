package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.util.List;
import java.util.Set;

/** Validates explanation metadata attached to a production evaluator response. */
final class EvaluatorMetadataValidator {
  /** Maximum accepted explanation length. */
  private static final int MAX_JUSTIFICATION_LENGTH = 280;
  /** Metadata property containing explanations. */
  private static final String JUSTIFICATION_FIELD = "justification";
  /** Metadata property containing evaluator confidence. */
  private static final String CONFIDENCE_FIELD = "confidence";
  /** Allowed metadata properties. */
  private static final Set<String> METADATA_FIELDS = Set.of(JUSTIFICATION_FIELD, CONFIDENCE_FIELD);
  /** Expected active rubric unit IDs. */
  private final List<String> expectedKeys;

  EvaluatorMetadataValidator(List<String> expectedKeysParam) {
    expectedKeys = List.copyOf(expectedKeysParam);
  }

  void validate(JsonNode metadata) {
    if (!metadata.isObject() || !containsOnly(metadata)) {
      throw new InvalidModelResponseException("Metadata explicada del evaluador inválida");
    }
    JsonNode justifications = metadata.get(JUSTIFICATION_FIELD);
    if (justifications == null || !justifications.isObject()
        || justifications.size() != expectedKeys.size()) {
      throw new InvalidModelResponseException("Metadata explicada inválida: justification");
    }
    validateConfidence(metadata.get(CONFIDENCE_FIELD));
    validateJustifications(justifications);
  }

  private static void validateConfidence(JsonNode confidence) {
    if (confidence == null || !confidence.isNumber()
        || confidence.decimalValue().signum() < 0
        || confidence.decimalValue().compareTo(BigDecimal.ONE) > 0) {
      throw new InvalidModelResponseException("Metadata explicada inválida: confidence");
    }
  }

  private void validateJustifications(JsonNode justifications) {
    for (String key : expectedKeys) {
      JsonNode text = justifications.get(key);
      if (text == null || !text.isTextual() || text.asText().isBlank()
          || text.asText().strip().length() > MAX_JUSTIFICATION_LENGTH) {
        throw new InvalidModelResponseException("Justificación inválida para " + key
            + " (máximo " + MAX_JUSTIFICATION_LENGTH + " caracteres)");
      }
    }
  }

  private static boolean containsOnly(JsonNode node) {
    var names = node.fieldNames();
    while (names.hasNext()) {
      if (!METADATA_FIELDS.contains(names.next())) {
        return false;
      }
    }
    return true;
  }
}
