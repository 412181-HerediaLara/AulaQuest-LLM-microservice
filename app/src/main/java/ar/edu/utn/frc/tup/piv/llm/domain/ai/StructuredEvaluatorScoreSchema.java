package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.StructuredResponseParser;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Set;

/** Validates the WP10-B envelope and optional production explanation metadata. */
final class StructuredEvaluatorScoreSchema {
  /** Shared parser for provider response JSON. */
  private static final ObjectMapper MAPPER = new ObjectMapper();
  /** Schema version property. */
  private static final String SCHEMA_VERSION_FIELD = "schemaVersion";
  /** Profile hash property. */
  private static final String PROFILE_HASH_FIELD = "profileHash";
  /** Structured score array property. */
  private static final String SCORES_FIELD = "scores";
  /** Allowed top level fields in the WP10-B response. */
  private static final Set<String> ROOT_FIELDS = Set.of(
      SCHEMA_VERSION_FIELD, PROFILE_HASH_FIELD, SCORES_FIELD, "metadata");
  /** Expected active rubric dimensions. */
  private final List<String> expectedKeys;
  /** Expected hash of the immutable profile snapshot, when bound. */
  private final String expectedProfileHash;
  /** Validates optional explanation metadata. */
  private final EvaluatorMetadataValidator metadataValidator;

  StructuredEvaluatorScoreSchema(List<String> expectedKeysParam) {
    this(expectedKeysParam, null);
  }

  StructuredEvaluatorScoreSchema(List<String> expectedKeysParam, String expectedProfileHashParam) {
    expectedKeys = List.copyOf(expectedKeysParam);
    expectedProfileHash = expectedProfileHashParam;
    metadataValidator = new EvaluatorMetadataValidator(expectedKeys);
  }

  void validate(String text) {
    validate(text, true);
  }

  void validateEnvelope(String text) {
    validate(text, false);
  }

  private void validate(String text, boolean requireExplanation) {
    JsonNode root = readRoot(text);
    if (root == null || !root.isObject() || !containsOnly(root, ROOT_FIELDS)) {
      throw new InvalidModelResponseException("Envelope EVALUATOR inválido");
    }
    JsonNode metadata = root.get("metadata");
    validateEnvelopeShape(root, metadata, requireExplanation);
    validateStructuredScores(root);
    if (metadata != null) {
      metadataValidator.validate(metadata);
    }
  }

  private static JsonNode readRoot(String text) {
    try {
      return MAPPER.readTree(text);
    } catch (Exception malformed) {
      throw new InvalidModelResponseException("La respuesta del evaluador no es JSON válido", malformed);
    }
  }

  private void validateEnvelopeShape(JsonNode root, JsonNode metadata, boolean requireExplanation) {
    JsonNode scores = root.get(SCORES_FIELD);
    if (scores == null || !scores.isArray() || expectedKeys.isEmpty()) {
      String message = expectedKeys.isEmpty()
          ? "La rúbrica no define dimensiones" : "Envelope EVALUATOR incompleto";
      throw new InvalidModelResponseException(message);
    }
    if (requireExplanation && metadata == null) {
      throw new InvalidModelResponseException("Metadata explicada EVALUATOR requerida");
    }
    if (metadata != null && !metadata.isObject()) {
      throw new InvalidModelResponseException("Metadata EVALUATOR inválida");
    }
  }

  private void validateStructuredScores(JsonNode root) {
    try {
      StructuredResponseParser.parse(envelopeOnly(root), expectedProfileHash == null
              ? root.path(PROFILE_HASH_FIELD).asText() : expectedProfileHash,
          Set.copyOf(expectedKeys));
    } catch (RuntimeException invalidEnvelope) {
      throw new InvalidModelResponseException(invalidEnvelope.getMessage(), invalidEnvelope);
    }
  }

  private String envelopeOnly(JsonNode root) {
    var envelope = MAPPER.createObjectNode();
    envelope.set(SCHEMA_VERSION_FIELD, root.get(SCHEMA_VERSION_FIELD));
    envelope.set(PROFILE_HASH_FIELD, root.get(PROFILE_HASH_FIELD));
    envelope.set(SCORES_FIELD, root.get(SCORES_FIELD));
    return envelope.toString();
  }

  static void validateEnvelope(String text, String profileHash, Set<String> unitIds) {
    new StructuredEvaluatorScoreSchema(List.copyOf(unitIds), profileHash).validateEnvelope(text);
  }

  private static boolean containsOnly(JsonNode node, Set<String> fields) {
    var names = node.fieldNames();
    while (names.hasNext()) {
      if (!fields.contains(names.next())) {
        return false;
      }
    }
    return true;
  }
}
