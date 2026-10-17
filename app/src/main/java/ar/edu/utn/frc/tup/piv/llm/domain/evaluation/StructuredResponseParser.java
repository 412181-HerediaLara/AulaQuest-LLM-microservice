package ar.edu.utn.frc.tup.piv.llm.domain.evaluation;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;

/** Strictly validates model JSON; it never repairs or extracts a response. */
public final class StructuredResponseParser {
  private StructuredResponseParser() { }
  /** Parses a JSON response and requires an exact profile and unit set.
   * @param rawResponse response body supplied by the gateway
   * @param expectedProfileHash profile snapshot hash
   * @param expectedUnitIds active unit IDs in the snapshot
   * @return validated immutable response
   */
  public static StructuredModelResponse parse(
      String rawResponse, String expectedProfileHash, Set<String> expectedUnitIds) {
    return ResponseValidator.parse(rawResponse, expectedProfileHash, expectedUnitIds);
  }

  /** Isolated implementation keeps parsing and validation branches cohesive. */
  private static final class ResponseValidator {
  /** Generic code for malformed structured JSON. */
  private static final String MALFORMED = "MODEL_RESPONSE_MALFORMED";
  /** Generic code for omitted required fields or active units. */
  private static final String FIELD_MISSING = "MODEL_RESPONSE_FIELD_MISSING";
  /** Generic code for invalid JSON value types or extra properties. */
  private static final String TYPE_INVALID = "MODEL_RESPONSE_TYPE_INVALID";
  /** Generic code for JSON mixed with non-JSON text. */
  private static final String EMBEDDED = "MODEL_RESPONSE_EMBEDDED_JSON";
  /** Generic code for a different output schema version. */
  private static final String SCHEMA = "MODEL_RESPONSE_SCHEMA_MISMATCH";
  /** Generic code for a profile hash mismatch. */
  private static final String PROFILE = "MODEL_RESPONSE_PROFILE_MISMATCH";
  /** Generic code for a unit absent from the snapshot. */
  private static final String UNKNOWN_UNIT = "MODEL_RESPONSE_UNIT_UNKNOWN";
  /** Generic code for an out-of-range unit score. */
  private static final String RANGE = "MODEL_RESPONSE_SCORE_OUT_OF_RANGE";
  /** Generic code for repeated unit identifiers. */
  private static final String DUPLICATE = "MODEL_RESPONSE_SCORE_DUPLICATED";
  /** Accepted response envelope fields. */
  private static final Set<String> ROOT_FIELDS = Set.of("schemaVersion", "profileHash", "scores");

  private static StructuredModelResponse parse(
      String rawResponse, String expectedProfileHash, Set<String> expectedUnitIds) {
    if (invalidInputs(rawResponse, expectedProfileHash, expectedUnitIds)) {
      throw failure(FIELD_MISSING);
    }
    JsonNode root = ResponseJson.readRoot(rawResponse.strip());
    ResponseJson.checkFields(root, ROOT_FIELDS);
    ResponseJson.requireFields(root, ROOT_FIELDS);
    JsonNode schema = root.get("schemaVersion");
    String profileHash = readProfileHash(root, expectedProfileHash);
    Map<String, Integer> scores = ResponseScores.read(root.get("scores"), expectedUnitIds);
    if (!scores.keySet().equals(Set.copyOf(expectedUnitIds))) {
      throw failure(FIELD_MISSING);
    }
    return new StructuredModelResponse(schema.textValue(), profileHash, scores);
  }

  private static boolean invalidInputs(
      String rawResponse, String expectedProfileHash, Set<String> expectedUnitIds) {
    return rawResponse == null || rawResponse.isBlank() || expectedProfileHash == null
        || !expectedProfileHash.matches("[0-9a-f]{64}") || expectedUnitIds == null
        || expectedUnitIds.isEmpty()
        || expectedUnitIds.stream().anyMatch(id -> id == null || id.isBlank());
  }

  private static String readProfileHash(JsonNode root, String expectedProfileHash) {
    JsonNode schema = root.get("schemaVersion");
    JsonNode profile = root.get("profileHash");
    if (!schema.isTextual() || !profile.isTextual()
        || !profile.textValue().matches("[0-9a-f]{64}")) {
      throw failure(TYPE_INVALID);
    }
    if (!"1.0".equals(schema.textValue())) {
      throw failure(SCHEMA);
    }
    if (!expectedProfileHash.equals(profile.textValue())) {
      throw failure(PROFILE);
    }
    return profile.textValue();
  }

    private static IllegalArgumentException failure(String code) {
    return new IllegalArgumentException(code);
  }

  }

  /** Parses JSON and rejects trailing or duplicate values. */
  private static final class ResponseJson {
    /** Mapper rejects duplicate properties and trailing JSON values. */
    private static final ObjectMapper MAPPER = new ObjectMapper(JsonFactory.builder()
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .disable(StreamReadFeature.INCLUDE_SOURCE_IN_LOCATION).build())
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    private static JsonNode readRoot(String rawResponse) {
      if (!rawResponse.startsWith("{")) {
        throw ResponseValidator.failure(ResponseValidator.EMBEDDED);
      }
      if (!rawResponse.endsWith("}")) {
        String failureCode = rawResponse.contains("}")
            ? ResponseValidator.EMBEDDED : "MODEL_RESPONSE_TRUNCATED";
        throw ResponseValidator.failure(failureCode);
      }
      JsonNode root;
      try {
        root = MAPPER.readTree(rawResponse);
      } catch (Exception invalidJson) {
        throw new IllegalArgumentException(ResponseValidator.MALFORMED, invalidJson);
      }
      if (root == null || !root.isObject()) {
        throw ResponseValidator.failure(ResponseValidator.TYPE_INVALID);
      }
      return root;
    }

    private static void checkFields(JsonNode node, Set<String> allowed) {
      Iterator<String> names = node.fieldNames();
      while (names.hasNext()) {
        if (!allowed.contains(names.next())) {
          throw ResponseValidator.failure(ResponseValidator.TYPE_INVALID);
        }
      }
    }

    private static void requireFields(JsonNode node, Set<String> required) {
      if (!containsAll(node, required)) {
        throw ResponseValidator.failure(ResponseValidator.FIELD_MISSING);
      }
    }

    private static boolean containsAll(JsonNode node, Set<String> fields) {
      return fields.stream().allMatch(node::has);
    }
  }

  /** Validates complete and unique scores for active units. */
  private static final class ResponseScores {
    /** Allowed score object properties. */
    private static final Set<String> SCORE_FIELDS = Set.of("unitId", "score");
    /** Maximum score for an evaluation unit. */
    private static final int MAX_SCORE = 100;

    private static Map<String, Integer> read(JsonNode scoresNode, Set<String> expectedUnitIds) {
      if (!scoresNode.isArray()) {
        throw ResponseValidator.failure(ResponseValidator.TYPE_INVALID);
      }
      Map<String, Integer> scores = new java.util.HashMap<>();
      for (JsonNode item : scoresNode) {
        add(scores, item, expectedUnitIds);
      }
      return scores;
    }

    private static void add(
        Map<String, Integer> scores, JsonNode item, Set<String> expectedUnitIds) {
      if (!item.isObject()) {
        throw ResponseValidator.failure(ResponseValidator.TYPE_INVALID);
      }
      ResponseJson.checkFields(item, SCORE_FIELDS);
      ResponseJson.requireFields(item, SCORE_FIELDS);
      JsonNode unit = item.get("unitId");
      JsonNode score = item.get("score");
      if (!unit.isTextual() || !score.isIntegralNumber() || !score.canConvertToInt()) {
        throw ResponseValidator.failure(ResponseValidator.TYPE_INVALID);
      }
      String unitId = unit.textValue();
      if (!expectedUnitIds.contains(unitId)) {
        throw ResponseValidator.failure(ResponseValidator.UNKNOWN_UNIT);
      }
      int value = score.intValue();
      if (value < 0 || value > MAX_SCORE) {
        throw ResponseValidator.failure(ResponseValidator.RANGE);
      }
      if (scores.putIfAbsent(unitId, value) != null) {
        throw ResponseValidator.failure(ResponseValidator.DUPLICATE);
      }
    }
  }
}
