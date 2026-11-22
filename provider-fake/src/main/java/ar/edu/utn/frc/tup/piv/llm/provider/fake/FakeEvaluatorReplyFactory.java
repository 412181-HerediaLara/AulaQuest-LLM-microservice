package ar.edu.utn.frc.tup.piv.llm.provider.fake;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Genera las salidas determinísticas legacy y WP10-B del evaluador fake. */
final class FakeEvaluatorReplyFactory {
  /** Línea de dimensión declarada en el prompt del evaluador. */
  private static final Pattern DIMENSION_LINE = Pattern.compile("(?m)^- (\\S+) \\(peso \\S+\\):");
  /** Línea de dimensión de una rúbrica modular: {@code clave (nombre, peso N): ...}. */
  private static final Pattern MODULAR_DIMENSION_LINE =
      Pattern.compile("(?m)^([\\p{Ll}\\p{Nd}_]+) \\([^\\n]*, peso [^)\\n]*\\):");
  /** Hash del perfil que activa el contrato WP10-B. */
  private static final Pattern PROFILE_HASH = Pattern.compile("\\\"profileHash\\\":\\\"([0-9a-f]{64})\\\"");
  /** Pedido del envelope WP10-B sin hash (calibración de curso). */
  private static final String STRUCTURED_MARKER = "schemaVersion=\"1.0\"";
  /** Campo que señala que se debe incluir justificación y confianza. */
  private static final String EXPLAINED_MARKER = "\"justification\"";
  /** Versión del formato del equipo de evaluadores (nivel, puntaje y cita). */
  private static final String TEAM_MARKER = "\"schemaVersion\":\"team-1.0\"";
  /** Puntaje desde el que el nivel fake es medio. */
  private static final int MEDIUM_FROM = 60;
  /** Puntaje desde el que el nivel fake es alto. */
  private static final int HIGH_FROM = 80;
  /** Confianza fija declarada por el proveedor de prueba. */
  private static final double FAKE_CONFIDENCE = 0.8;
  /** Puntaje mínimo inclusive de la salida fake. */
  private static final int SCORE_MIN = 55;
  /** Cantidad de valores posibles en el rango de puntajes. */
  private static final int SCORE_SPAN = 41;
  /** Variación máxima entre dimensiones. */
  private static final int DIMENSION_SPREAD = 6;
  /** Dimensiones por defecto cuando el prompt no declara ninguna. */
  private static final List<String> DIMENSIONS =
      List.of("autonomy", "clarity", "progression", "compliance", "efficiency");

  /** Serializador JSON compartido con el adaptador. */
  private final ObjectMapper json;

  FakeEvaluatorReplyFactory(ObjectMapper jsonParam) {
    this.json = jsonParam;
  }

  /** Arma un JSON de puntajes determinístico por hash del prompt, en el rango
   * [{@value #SCORE_MIN}, {@value #SCORE_MIN} + {@value #SCORE_SPAN} - 1] con
   * una pequeña variación por dimensión; no evalúa nada real.
   * @param prompt contexto del desafío y transcripción a "evaluar".
   * @return puntajes legacy o el envelope WP10-B cuando el prompt declara un perfil. */
  String create(String prompt) {
    int base = SCORE_MIN + Math.floorMod(prompt.hashCode(), SCORE_SPAN);
    Map<String, Object> scores = new LinkedHashMap<>();

    List<String> keys = new ArrayList<>();
    Matcher m = DIMENSION_LINE.matcher(prompt);
    while (m.find()) {
      keys.add(m.group(1));
    }
    if (keys.isEmpty()) {
      Matcher modular = MODULAR_DIMENSION_LINE.matcher(prompt);
      while (modular.find()) {
        keys.add(modular.group(1));
      }
    }
    if (keys.isEmpty()) {
      keys = DIMENSIONS;
    }

    List<Map<String, Object>> structuredScores = new ArrayList<>();
    for (int index = 0; index < keys.size(); index++) {
      int value = score(prompt, index, base);
      scores.put(keys.get(index), value);
      structuredScores.add(Map.of("unitId", keys.get(index), "score", value));
    }
    if (prompt.contains(TEAM_MARKER)) {
      return serializeEvaluatorReply(teamReply(keys, structuredScores));
    }
    Matcher profileMatcher = PROFILE_HASH.matcher(prompt);
    boolean withHash = profileMatcher.find();
    if (withHash || prompt.contains(STRUCTURED_MARKER)) {
      Map<String, Object> envelope = new LinkedHashMap<>();
      envelope.put("schemaVersion", "1.0");
      if (withHash) {
        envelope.put("profileHash", profileMatcher.group(1));
      }
      envelope.put("scores", structuredScores);
      if (prompt.contains(EXPLAINED_MARKER)) {
        envelope.put("metadata", evaluatorMetadata(keys));
      }
      return serializeEvaluatorReply(envelope);
    }
    if (prompt.contains(EXPLAINED_MARKER)) {
      scores.put("justification", evaluatorJustifications(keys));
      scores.put("confidence", FAKE_CONFIDENCE);
    }
    return serializeEvaluatorReply(scores);
  }

  // Formato del equipo: por dimensión nivel, puntaje y cita del turno 0.
  private static Map<String, Object> teamReply(List<String> keys, List<Map<String, Object>> scores) {
    List<Map<String, Object>> dimensions = new ArrayList<>();
    for (int index = 0; index < keys.size(); index++) {
      dimensions.add(teamDimension(keys.get(index), (Integer) scores.get(index).get("score")));
    }
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("schemaVersion", "team-1.0");
    body.put("dimensions", dimensions);
    return body;
  }

  private static Map<String, Object> teamDimension(String key, int value) {
    Map<String, Object> entry = new LinkedHashMap<>();
    entry.put("unitId", key);
    entry.put("level", value >= HIGH_FROM ? "high" : value >= MEDIUM_FROM ? "medium" : "low");
    entry.put("score", value);
    entry.put("citation", Map.of("turn", 0, "text", "Cita fake de " + key));
    return entry;
  }

  private static int score(String prompt, int index, int base) {
    int spread = Math.floorMod(prompt.hashCode() + index * DIMENSION_SPREAD, DIMENSION_SPREAD + 1);
    return Math.min(SCORE_MIN + SCORE_SPAN - 1,
        Math.max(SCORE_MIN, base - DIMENSION_SPREAD / 2 + spread));
  }

  private static Map<String, Object> evaluatorMetadata(List<String> keys) {
    Map<String, Object> metadata = new LinkedHashMap<>();
    metadata.put("justification", evaluatorJustifications(keys));
    metadata.put("confidence", FAKE_CONFIDENCE);
    return metadata;
  }

  private static Map<String, String> evaluatorJustifications(List<String> keys) {
    Map<String, String> justifications = new LinkedHashMap<>();
    keys.forEach(key -> justifications.put(key, "Justificación fake de " + key + "."));
    return justifications;
  }

  private String serializeEvaluatorReply(Map<String, Object> body) {
    try {
      return json.writeValueAsString(body);
    } catch (Exception exception) {
      throw new IllegalStateException("No se pudo serializar el puntaje fake", exception);
    }
  }


}
