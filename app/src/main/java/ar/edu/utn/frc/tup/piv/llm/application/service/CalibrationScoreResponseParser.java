package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Dimension;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.JsonObjectExtractor;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.StructuredResponseParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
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
    return parseScores(value, null, true, false);
  }

  Map<Dimension, Integer> parseScores(String value, String expectedProfileHash) {
    return parseScores(value, expectedProfileHash, false, false);
  }

  /** Como {@link #parseScores(String, String)}, pero el hash del perfil lo pone
   * el servidor y se ignora el que devuelva el modelo.
   * @param value respuesta cruda del evaluador (rúbrica estándar)
   * @param serverProfileHash hash del perfil calculado por el servidor
   * @return puntaje entero por dimensión
   * @throws IllegalArgumentException si el formato no es válido */
  Map<Dimension, Integer> parseScoresWithServerHash(String value, String serverProfileHash) {
    return parseScores(value, serverProfileHash, false, true);
  }

  private Map<Dimension, Integer> parseScores(
      String value, String expectedProfileHash, boolean allowLegacy, boolean serverHash) {
    try {
      JsonNode root = readObject(JsonObjectExtractor.extract(value));
      if (root.has(SCORES_FIELD)) {
        return parseInstitutionalEnvelope(root, expectedProfileHash, serverHash);
      }
      if (!allowLegacy) {
        throw new IllegalArgumentException("Se requiere el envelope WP10-B");
      }
      return parseLegacyInstitutional(root);
    } catch (Exception error) {
      throw responseFormatError(error);
    }
  }

  private Map<Dimension, Integer> parseInstitutionalEnvelope(
      JsonNode root, String profileHash, boolean serverHash) {
    requireProfileHash(profileHash);
    Set<String> keys = java.util.Arrays.stream(Dimension.values())
        .map(dimension -> dimension.name().toLowerCase(Locale.ROOT))
        .collect(java.util.stream.Collectors.toSet());
    StructuredResponseParser.parse(
        structuredEnvelope(root, profileHash, serverHash), profileHash, keys);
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
      if (!validLegacyScore(score)) {
        throw new IllegalArgumentException("Puntaje de proveedor inválido");
      }
      result.put(dimension, score.intValue());
    }
    return Map.copyOf(result);
  }

  // Con serverHash el hash lo pone el servidor y el del modelo se ignora:
  // copiar 64 caracteres falla en modelos chicos y repetirlo no prueba nada.
  private String structuredEnvelope(JsonNode root, String profileHash, boolean serverHash) {
    var envelope = json.createObjectNode();
    envelope.set("schemaVersion", root.get("schemaVersion"));
    if (serverHash) {
      envelope.put("profileHash", profileHash);
    } else {
      envelope.set("profileHash", root.get("profileHash"));
    }
    envelope.set(SCORES_FIELD, root.get(SCORES_FIELD));
    return envelope.toString();
  }

  /** @param value respuesta cruda del evaluador (puede venir con fences de
   *     Markdown)
   * @param dimensionKeys claves de dimensión esperadas
   * @return puntaje entero por dimensión
   * @throws IllegalArgumentException si la respuesta no es JSON válido */
  Map<String, Integer> parseScoresModular(String value, List<String> dimensionKeys) {
    return parseScoresModular(value, dimensionKeys, null, true, false);
  }

  Map<String, Integer> parseScoresModular(
      String value, List<String> dimensionKeys, String expectedProfileHash) {
    return parseScoresModular(value, dimensionKeys, expectedProfileHash, false, false);
  }

  /** Como {@link #parseScoresModular(String, List, String)}, pero se
   * ignora el hash del modelo.
   * @param value respuesta cruda del evaluador
   * @param dimensionKeys claves de dimensión esperadas
   * @param serverProfileHash hash del perfil calculado por el servidor
   * @return puntaje entero por dimensión */
  Map<String, Integer> parseScoresModularWithServerHash(
      String value, List<String> dimensionKeys, String serverProfileHash) {
    return parseScoresModular(value, dimensionKeys, serverProfileHash, false, true);
  }

  private Map<String, Integer> parseScoresModular(String value, List<String> dimensionKeys,
      String expectedProfileHash, boolean allowLegacy, boolean serverHash) {
    try {
      JsonNode root = readObject(JsonObjectExtractor.extract(stripMarkdown(value)));
      if (root.has(SCORES_FIELD)) {
        return parseModularEnvelope(root, dimensionKeys, expectedProfileHash, serverHash);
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
      JsonNode root, List<String> dimensionKeys, String profileHash, boolean serverHash) {
    requireProfileHash(profileHash);
    StructuredResponseParser.parse(
        structuredEnvelope(root, profileHash, serverHash), profileHash, Set.copyOf(dimensionKeys));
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
      if (!validLegacyScore(score)) {
        throw new IllegalArgumentException("Puntaje de proveedor inválido");
      }
      result.put(key, score.intValue());
    }
    return Map.copyOf(result);
  }

  private JsonNode readObject(String text) throws JsonProcessingException {
    JsonNode root = json.reader().with(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY).readTree(text);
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

  private static boolean validLegacyScore(JsonNode score) {
    return score != null && score.isIntegralNumber() && score.canConvertToInt() && validScore(score.intValue());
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
