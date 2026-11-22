package ar.edu.utn.frc.tup.piv.llm.application.service.authoring;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.ProposedGoldenCase;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricBundle;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Lee los casos de golden set del bundle: turnos, notas y justificaciones por
 * exactamente las claves de la rúbrica. */
final class BundleCasesReader {
  /** Campos de un caso. */
  private static final Set<String> CASE_FIELDS = Set.of("level_hint", "transcript", "reference_scores",
      "score_justifications", "rehearsal_scores");
  /** Campos de un turno. */
  private static final Set<String> TURN_FIELDS = Set.of("role", "content");
  /** Roles admitidos. */
  private static final Set<String> ROLES = Set.of("STUDENT", "TUTOR");
  /** Turnos mínimos. */
  private static final int MIN_TURNS = 2;
  /** Turnos máximos. */
  private static final int MAX_TURNS = 12;
  /** Largo máximo de un turno o una justificación. */
  private static final int MAX_TEXT = 2000;
  /** Claves distintas de las de la rúbrica. */
  static final String KEYS_MISMATCH = "KEYS_MISMATCH";
  /** Conversación sin alumno o sin tutor. */
  static final String ROLES_MISSING = "ROLES_MISSING";
  /** Justificación por defecto cuando el docente no la especifica. */
  static final String DEFAULT_JUSTIFICATION = "Puntaje asignado por el docente sin justificación adicional.";

  private BundleCasesReader() {
  }

  /** @param reader lector con los errores
   * @param node lista de casos
   * @param keys claves de la rúbrica
   * @return los casos válidos, en orden */
  static List<ProposedGoldenCase> read(BundleReader reader, JsonNode node, List<String> keys) {
    JsonNode items = reader.array(node, "golden_cases", RubricBundle.MIN_CASES, RubricBundle.MAX_CASES);
    List<ProposedGoldenCase> cases = new ArrayList<>();
    if (items == null) {
      return cases;
    }
    for (int i = 0; i < items.size(); i++) {
      ProposedGoldenCase item = goldenCase(reader, items.get(i), "golden_cases[" + i + "]", keys);
      if (item != null) {
        cases.add(item);
      }
    }
    return cases;
  }

  private static ProposedGoldenCase goldenCase(BundleReader reader, JsonNode node, String path, List<String> keys) {
    JsonNode item = reader.object(node, path, CASE_FIELDS);
    if (item == null) {
      return null;
    }
    String level = reader.optionalText(item.get("level_hint"), path + ".level_hint", MAX_TEXT);
    if (level != null && !ProposedGoldenCase.LEVELS.contains(level)) {
      reader.add(path + ".level_hint", BundleReader.INVALID_VALUE, "Tiene que ser LOW, MEDIUM o HIGH");
    }
    var turns = transcript(reader, item.get("transcript"), path + ".transcript");
    var scores = scores(reader, item.get("reference_scores"), path + ".reference_scores", keys);
    var reasons = justifications(reader, item.get("score_justifications"), path + ".score_justifications", keys);
    // El ensayo del evaluador es solo comparación: se guarda junto al caso,
    // aparte de la referencia. Ausente o nulo es un caso sin ensayo.
    var rehearsal = BundleRehearsalReader.read(reader, item.get("rehearsal_scores"), path + ".rehearsal_scores", keys);
    if (turns.isEmpty() || scores.isEmpty() || reasons.isEmpty() || rehearsal.isEmpty()) {
      return null;
    }
    return new ProposedGoldenCase(level, turns.get(), scores.get(), reasons.get(), rehearsal.get(), null, null);
  }

  private static Optional<List<ProposedGoldenCase.Turn>> transcript(BundleReader reader, JsonNode node, String path) {
    JsonNode items = reader.array(node, path, MIN_TURNS, MAX_TURNS);
    if (items == null) {
      return Optional.empty();
    }
    List<ProposedGoldenCase.Turn> turns = new ArrayList<>();
    Set<String> roles = new HashSet<>();
    for (int i = 0; i < items.size(); i++) {
      ProposedGoldenCase.Turn turn = turn(reader, items.get(i), path + "[" + i + "]");
      if (turn != null) {
        roles.add(turn.role());
        turns.add(turn);
      }
    }
    if (turns.size() != items.size()) {
      return Optional.empty();
    }
    if (!roles.containsAll(ROLES)) {
      reader.add(path, ROLES_MISSING, "La conversación necesita al menos un turno STUDENT y uno TUTOR");
      return Optional.empty();
    }
    return Optional.of(turns);
  }

  private static ProposedGoldenCase.Turn turn(BundleReader reader, JsonNode node, String path) {
    JsonNode item = reader.object(node, path, TURN_FIELDS);
    if (item == null) {
      return null;
    }
    String role = reader.requiredText(item.get("role"), path + ".role", MAX_TEXT);
    String content = reader.requiredText(item.get("content"), path + ".content", MAX_TEXT);
    if (role != null && !ROLES.contains(role)) {
      reader.add(path + ".role", BundleReader.INVALID_VALUE, "Tiene que ser STUDENT o TUTOR");
      return null;
    }
    if (role == null || content == null) {
      return null;
    }
    return new ProposedGoldenCase.Turn(role, BundleReader.clean(content));
  }

  static Optional<Map<String, Integer>> scores(BundleReader reader, JsonNode node, String path, List<String> keys) {
    JsonNode item = reader.object(node, path, Set.copyOf(keys));
    if (item == null || !hasAll(reader, item, path, keys)) {
      return Optional.empty();
    }
    Map<String, Integer> scores = new LinkedHashMap<>();
    for (String key : keys) {
      int score = reader.score(item.get(key), path + "." + key);
      if (score >= 0) {
        scores.put(key, score);
      }
    }
    return scores.size() == keys.size() ? Optional.of(scores) : Optional.empty();
  }

  private static Optional<Map<String, String>> justifications(BundleReader reader, JsonNode node, String path,
      List<String> keys) {
    JsonNode item = node == null || node.isNull() ? null : reader.object(node, path, Set.copyOf(keys));
    if (item == null && node != null && !node.isNull()) {
      return Optional.empty();
    }
    Map<String, String> reasons = new LinkedHashMap<>();
    for (String key : keys) {
      String raw = reader.optionalText(item == null ? null : item.get(key), path + "." + key, MAX_TEXT);
      String clean = BundleReader.clean(raw);
      if (clean == null || clean.isBlank()) {
        clean = DEFAULT_JUSTIFICATION;
      }
      reasons.put(key, clean);
    }
    return reasons.size() == keys.size() ? Optional.of(reasons) : Optional.empty();
  }

  private static boolean hasAll(BundleReader reader, JsonNode item, String path, List<String> keys) {
    List<String> missing = keys.stream().filter(key -> !item.has(key)).toList();
    if (!missing.isEmpty()) {
      reader.add(path, KEYS_MISMATCH, "Faltan las claves " + String.join(", ", missing));
    }
    return missing.isEmpty() && item.size() == keys.size();
  }
}
