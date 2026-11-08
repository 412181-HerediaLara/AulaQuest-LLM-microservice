package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.client;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;

/** Validates evidence before scalar coercion can change a verdict. */
public final class ModerationResponseParser {
  /** Rejects ambiguous evidence before a repeated key can change a verdict. */
  private static final JsonMapper JSON = JsonMapper.builder(JsonFactory.builder()
      .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
      .disable(StreamReadFeature.INCLUDE_SOURCE_IN_LOCATION).build())
      .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();

  private ModerationResponseParser() { }

  /** @param raw provider response, never logged
   * @return structurally valid evidence
   * @throws IllegalStateException if evidence cannot support a verdict */
  public static ModerationApiResponse parse(String raw) {
    if (raw == null || raw.isBlank()) {
      throw invalid();
    }
    try {
      JsonNode root = JSON.readTree(raw);
      JsonNode results = root == null ? null : root.get("results");
      if (results == null || !results.isArray() || results.size() != 1) {
        throw invalid();
      }
      JsonNode item = results.get(0);
      if (!item.isObject() || !item.path("flagged").isBoolean()) {
        throw invalid();
      }
      requireValues(item.get("categories"), false);
      requireValues(item.get("category_scores"), true);
      return JSON.treeToValue(root, ModerationApiResponse.class);
    } catch (JsonProcessingException failure) {
      throw new IllegalStateException("Invalid moderation provider response", failure);
    }
  }

  private static void requireValues(JsonNode values, boolean scores) {
    if (values == null || values.isNull()) {
      return;
    }
    if (!values.isObject()) {
      throw invalid();
    }
    for (JsonNode value : values) {
      if (scores ? !value.isNumber() || !Double.isFinite(value.doubleValue())
          || value.doubleValue() < 0.0 || value.doubleValue() > 1.0 : !value.isBoolean()) {
        throw invalid();
      }
    }
  }

  private static IllegalStateException invalid() {
    return new IllegalStateException("Invalid moderation provider evidence");
  }
}
