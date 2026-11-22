package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.ProposedGoldenCase;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.ReferenceScoreSource;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricBundle;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricBundleV2.GoldenCase;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Lee los casos de golden set de un bundle v2: turnos, notas por exactamente
 * las claves de las dimensiones, justificaciones opcionales y procedencia de
 * cada nota. */
final class RubricBundleV2CasesReader {
  /** Turnos mínimos de una conversación. */
  private static final int MIN_TURNS = 2;
  /** Turnos máximos de una conversación. */
  private static final int MAX_TURNS = 12;
  /** Largo máximo de un turno o una justificación. */
  private static final int MAX_TEXT = 2000;
  /** Largo máximo del enunciado del desafío en un caso. */
  private static final int MAX_CHALLENGE_CONTEXT = RubricBundleV2Reader.MAX_CHALLENGE_CONTEXT;
  /** Roles admitidos en un turno. */
  private static final Set<String> ROLES = Set.of("STUDENT", "TUTOR");

  private RubricBundleV2CasesReader() {
  }

  /** @param issues colector de errores y avisos
   * @param node lista de casos
   * @param keys claves de las dimensiones del bundle; {@code null} si el desafío
   *     hereda la rúbrica del curso: cada caso trae sus claves y el servicio las
   *     compara con las de la rúbrica heredada
   * @return los casos válidos, en orden; los inválidos ya quedaron como errores
   */
  static List<GoldenCase> read(BundleIssues issues, JsonNode node, List<String> keys) {
    JsonNode items = issues.array("/golden_cases", node, RubricBundle.MIN_CASES, RubricBundle.MAX_CASES, "casos");
    List<GoldenCase> cases = new ArrayList<>();
    if (items == null) {
      return cases;
    }
    for (int i = 0; i < items.size(); i++) {
      GoldenCase item = goldenCase(issues, items.get(i), BundleIssues.pointer("/golden_cases", String.valueOf(i)),
          i + 1, keys);
      if (item != null) {
        cases.add(item);
      }
    }
    return cases;
  }

  /** @param issues colector de errores y avisos
   * @param node el caso
   * @param path ruta del caso en los errores
   * @param number número del caso, para los mensajes
   * @param declared claves de las dimensiones
   * @return el caso válido, o {@code null} si tuvo errores */
  static GoldenCase goldenCase(BundleIssues issues, JsonNode node, String path, int number,
      List<String> declared) {
    JsonNode item = issues.object(path, node, RubricBundleV2Reader.CASE_FIELDS);
    if (item == null) {
      return null;
    }
    int before = issues.errorCount();
    List<String> keys = declared != null ? declared : BundleDimensionsReader.inheritedKeys(issues, item.get("reference_scores"),
        path + "/reference_scores");
    String level = level(issues, item.get("level_hint"), path + "/level_hint");
    List<ProposedGoldenCase.Turn> transcript = transcript(issues, item.get("transcript"), path + "/transcript");
    Map<String, Integer> scores = scores(issues, item.get("reference_scores"), path + "/reference_scores", keys,
        number);
    Map<String, String> reasons = reasons(issues, item.get("score_justifications"),
        path + "/score_justifications", keys);
    Map<String, ReferenceScoreSource> sources = sources(issues, item.get("score_source"), path + "/score_source",
        keys, number);
    String challengeContext = issues.optionalText(item.get("challenge_context"), path + "/challenge_context",
        MAX_CHALLENGE_CONTEXT);
    if (issues.errorCount() > before) {
      return null;
    }
    return new GoldenCase(level, transcript, scores, reasons, sources, challengeContext);
  }

  private static String level(BundleIssues issues, JsonNode node, String path) {
    String level = issues.optionalText(node, path, MAX_TEXT);
    if (level != null && !ProposedGoldenCase.LEVELS.contains(level)) {
      issues.error(path, BundleReader.INVALID_VALUE, "Tiene que ser LOW, MEDIUM o HIGH; llegó '" + level + "'");
      return null;
    }
    return level;
  }

  private static List<ProposedGoldenCase.Turn> transcript(BundleIssues issues, JsonNode node, String path) {
    JsonNode items = issues.array(path, node, MIN_TURNS, MAX_TURNS, "turnos");
    if (items == null) {
      return List.of();
    }
    int before = issues.errorCount();
    List<ProposedGoldenCase.Turn> turns = new ArrayList<>();
    Set<String> roles = new HashSet<>();
    for (int i = 0; i < items.size(); i++) {
      String turnPath = BundleIssues.pointer(path, String.valueOf(i));
      JsonNode turn = issues.object(turnPath, items.get(i), RubricBundleV2Reader.TURN_FIELDS);
      if (turn == null) {
        continue;
      }
      String role = issues.requiredText(turn.get("role"), turnPath + "/role", MAX_TEXT);
      String content = issues.requiredText(turn.get("content"), turnPath + "/content", MAX_TEXT);
      if (role != null && !ROLES.contains(role)) {
        issues.error(turnPath + "/role", BundleReader.INVALID_VALUE,
            "Tiene que ser STUDENT (alumno) o TUTOR (tutor); llegó '" + role + "'");
        continue;
      }
      if (role != null) {
        roles.add(role);
      }
      if (role != null && content != null) {
        turns.add(new ProposedGoldenCase.Turn(role, BundleReader.clean(content)));
      }
    }
    if (issues.errorCount() > before) {
      return List.of();
    }
    if (!roles.containsAll(ROLES)) {
      issues.error(path, BundleCasesReader.ROLES_MISSING,
          "La conversación necesita al menos un turno STUDENT y uno TUTOR");
      return List.of();
    }
    return turns;
  }

  private static Map<String, Integer> scores(BundleIssues issues, JsonNode node, String path, List<String> keys,
      int number) {
    Map<String, Integer> scores = new LinkedHashMap<>();
    JsonNode item = issues.object(path, node, Set.copyOf(keys));
    if (item == null) {
      return scores;
    }
    String caso = "del caso " + number;
    for (String key : keys) {
      String keyPath = BundleIssues.pointer(path, key);
      if (!item.has(key)) {
        issues.error(path, BundleCasesReader.KEYS_MISMATCH,
            "Falta la nota de '" + key + "' " + caso + ": cada caso necesita nota para todas las dimensiones");
        continue;
      }
      int score = issues.score(item.get(key), keyPath, "La nota de '" + key + "' " + caso);
      if (score >= 0) {
        scores.put(key, score);
      }
    }
    return scores;
  }

  private static Map<String, String> reasons(BundleIssues issues, JsonNode node, String path, List<String> keys) {
    Map<String, String> reasons = new LinkedHashMap<>();
    JsonNode item = node == null || node.isNull() ? null : issues.object(path, node, Set.copyOf(keys));
    for (String key : keys) {
      String text = issues.optionalText(item == null ? null : item.get(key), BundleIssues.pointer(path, key),
          MAX_TEXT);
      String clean = BundleReader.clean(text);
      reasons.put(key, clean == null || clean.isBlank() ? BundleCasesReader.DEFAULT_JUSTIFICATION : clean);
    }
    return reasons;
  }

  private static Map<String, ReferenceScoreSource> sources(BundleIssues issues, JsonNode node, String path,
      List<String> keys, int number) {
    Map<String, ReferenceScoreSource> sources = new LinkedHashMap<>();
    if (node == null || node.isNull()) {
      issues.warn(path, RubricBundleV2Reader.SCORE_SOURCE_MISSING,
          "El caso " + number + " no trae score_source: sus notas se toman como del docente (TEACHER)");
      keys.forEach(key -> sources.put(key, ReferenceScoreSource.TEACHER));
      return sources;
    }
    JsonNode item = issues.object(path, node, Set.copyOf(keys));
    if (item == null) {
      return sources;
    }
    for (String key : keys) {
      String keyPath = BundleIssues.pointer(path, key);
      if (!item.has(key)) {
        issues.error(keyPath, BundleReader.REQUIRED, "Falta la procedencia de la nota de '" + key + "' del caso "
            + number + " (TEACHER, TARGET o MODEL_ACCEPTED)");
        continue;
      }
      ReferenceScoreSource source = source(issues, item.get(key), keyPath);
      if (source != null) {
        sources.put(key, source);
      }
    }
    return sources;
  }

  private static ReferenceScoreSource source(BundleIssues issues, JsonNode node, String path) {
    if (node.isTextual()) {
      for (ReferenceScoreSource candidate : ReferenceScoreSource.values()) {
        if (candidate.name().equals(node.asText())) {
          return candidate;
        }
      }
    }
    issues.error(path, BundleReader.INVALID_VALUE, "Tiene que ser TEACHER, TARGET o MODEL_ACCEPTED");
    return null;
  }
}
