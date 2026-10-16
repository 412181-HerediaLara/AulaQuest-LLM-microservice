package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Dimension;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.JsonObjectExtractor;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.StructuredResponseParser;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Parses standard and modular WP10 evaluator score responses. */
final class CalibrationScoreResponseParser {
  /** Highest allowed score. */
  private static final int MAX_DIMENSION_SCORE = 100;
  /** Structured response scores property name. */
  private static final String SCORES_FIELD = "scores";
  /** Length of the JSON markdown fence prefix. */
  private static final int JSON_FENCE_LENGTH = "```json".length();
  /** Length of the generic markdown fence prefix. */
  private static final int MARKDOWN_FENCE_LENGTH = "```".length();
  /** JSON mapper used to parse provider responses. */
  private final ObjectMapper json;

  CalibrationScoreResponseParser(ObjectMapper jsonParam) {
    json = jsonParam;
  }

  /** @param value respuesta cruda del evaluador (rúbrica estándar)
   * @return puntaje entero por dimensión
   * @throws IllegalArgumentException si la respuesta no es JSON válido */
  Map<Dimension, Integer> parseScores(String value) {
    return parseScores(value, null, true);
  }

  Map<Dimension, Integer> parseScores(String value, String expectedProfileHash) {
    return parseScores(value, expectedProfileHash, false);
  }

  private Map<Dimension, Integer> parseScores(
      String value, String expectedProfileHash, boolean allowLegacy) {
    try {
      JsonNode root = readObject(JsonObjectExtractor.extract(value));
      if (root.has(SCORES_FIELD)) {
        return parseInstitutionalEnvelope(root, expectedProfileHash);
      }
      if (!allowLegacy) {
        throw new IllegalArgumentException("Se requiere el envelope WP10-B");
      }
      return parseLegacyInstitutional(root);
    } catch (Exception error) {
      throw responseFormatError(error);
    }
  }

  private Map<Dimension, Integer> parseInstitutionalEnvelope(JsonNode root, String profileHash) {
    requireProfileHash(profileHash);
    Set<String> keys = java.util.Arrays.stream(Dimension.values())
        .map(dimension -> dimension.name().toLowerCase(Locale.ROOT))
        .collect(java.util.stream.Collectors.toSet());
    StructuredResponseParser.parse(structuredEnvelope(root), profileHash, keys);
    Map<Dimension, Integer> result = new EnumMap<>(Dimension.class);
    for (JsonNode item : root.path(SCORES_FIELD)) {
      Dimension key = Dimension.valueOf(item.path("unitId").asText().toUpperCase(Locale.ROOT));
      int score = item.path("score").asInt(-1);
      if (!validScore(score) || result.put(key, score) != null) {
        throw new IllegalArgumentException("Puntaje estructurado inválido");
      }
    }
    if (result.size() != Dimension.values().length) {
      throw new IllegalArgumentException("Faltan dimensiones estructuradas");
    }
    return Map.copyOf(result);
  }

  private Map<Dimension, Integer> parseLegacyInstitutional(JsonNode root) {
    Map<Dimension, Integer> result = new EnumMap<>(Dimension.class);
    for (Dimension dimension : Dimension.values()) {
      JsonNode score = root.get(dimension.name());
      if (score == null) {
        score = root.get(dimension.name().toLowerCase(Locale.ROOT));
      }
      if (score == null || !score.isIntegralNumber() || !validScore(score.intValue())) {
        throw new IllegalArgumentException("Puntaje de proveedor inválido");
      }
      result.put(dimension, score.intValue());
    }
    return Map.copyOf(result);
  }

  private String structuredEnvelope(JsonNode root) {
    var envelope = json.createObjectNode();
    envelope.set("schemaVersion", root.get("schemaVersion"));
    envelope.set("profileHash", root.get("profileHash"));
    envelope.set(SCORES_FIELD, root.get(SCORES_FIELD));
    return envelope.toString();
  }

  /** @param value respuesta cruda del evaluador (puede venir con fences de
   *     Markdown)
   * @param dimensionKeys claves de dimensión esperadas
   * @return puntaje entero por dimensión
   * @throws IllegalArgumentException si la respuesta no es JSON válido */
  Map<String, Integer> parseScoresModular(String value, List<String> dimensionKeys) {
    return parseScoresModular(value, dimensionKeys, null, true);
  }

  Map<String, Integer> parseScoresModular(
      String value, List<String> dimensionKeys, String expectedProfileHash) {
    return parseScoresModular(value, dimensionKeys, expectedProfileHash, false);
  }

  private Map<String, Integer> parseScoresModular(
      String value, List<String> dimensionKeys, String expectedProfileHash, boolean allowLegacy) {
    try {
      JsonNode root = readObject(JsonObjectExtractor.extract(stripMarkdown(value)));
      if (root.has(SCORES_FIELD)) {
        return parseModularEnvelope(root, dimensionKeys, expectedProfileHash);
      }
      if (!allowLegacy) {
        throw new IllegalArgumentException("Se requiere el envelope WP10-B");
      }
      return parseLegacyModular(root, dimensionKeys);
    } catch (Exception error) {
      throw responseFormatError(error);
    }
  }

  private Map<String, Integer> parseModularEnvelope(
      JsonNode root, List<String> dimensionKeys, String profileHash) {
    requireProfileHash(profileHash);
    StructuredResponseParser.parse(structuredEnvelope(root), profileHash, Set.copyOf(dimensionKeys));
    Map<String, Integer> result = new LinkedHashMap<>();
    for (JsonNode item : root.path(SCORES_FIELD)) {
      String key = item.path("unitId").asText();
      int score = item.path("score").asInt(-1);
      if (!dimensionKeys.contains(key) || !validScore(score) || result.put(key, score) != null) {
        throw new IllegalArgumentException("Puntaje modular estructurado inválido");
      }
    }
    if (!result.keySet().equals(Set.copyOf(dimensionKeys))) {
      throw new IllegalArgumentException("Faltan dimensiones estructuradas");
    }
    return Map.copyOf(result);
  }

  private Map<String, Integer> parseLegacyModular(JsonNode root, List<String> dimensionKeys) {
    Map<String, Integer> result = new LinkedHashMap<>();
    for (String key : dimensionKeys) {
      JsonNode score = root.get(key);
      if (score == null || !score.isIntegralNumber() || !validScore(score.intValue())) {
        throw new IllegalArgumentException("Puntaje de proveedor inválido");
      }
      result.put(key, score.intValue());
    }
    return Map.copyOf(result);
  }

  private JsonNode readObject(String text) throws JsonProcessingException {
    JsonNode root = json.readTree(text);
    if (root == null || !root.isObject()) {
      throw new IllegalArgumentException("La respuesta del evaluador debe ser un objeto");
    }
    return root;
  }

  private static void requireProfileHash(String profileHash) {
    if (profileHash == null || profileHash.isBlank()) {
      throw new IllegalArgumentException("No se definió el hash del perfil activo");
    }
  }

  private static boolean validScore(int score) {
    return score >= 0 && score <= MAX_DIMENSION_SCORE;
  }

  private static IllegalArgumentException responseFormatError(Exception cause) {
    return new IllegalArgumentException(
        "La respuesta del proveedor no tiene el formato de evaluación requerido", cause);
  }

  private String stripMarkdown(String text) {
    if (text == null) {
      return "";
    }
    String trimmed = text.trim();
    if (trimmed.startsWith("```json")) {
      trimmed = trimmed.substring(JSON_FENCE_LENGTH);
    } else if (trimmed.startsWith("```")) {
      trimmed = trimmed.substring(MARKDOWN_FENCE_LENGTH);
    }
    if (trimmed.endsWith("```")) {
      trimmed = trimmed.substring(0, trimmed.length() - MARKDOWN_FENCE_LENGTH);
    }
    return trimmed.trim();
  }
}
