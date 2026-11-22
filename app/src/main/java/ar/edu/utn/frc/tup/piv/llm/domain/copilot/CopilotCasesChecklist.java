package ar.edu.utn.frc.tup.piv.llm.domain.copilot;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.GoldenSetLevelCoverage;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.StageChecklist.Code;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.StageChecklist.Item;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.CaseStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotDraftMeta.ReviewStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotLevel;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Checklist de la etapa CASES del copiloto: cantidad de casos, notas
 * confirmadas y cobertura por criterio (decisión 13 con la política nueva).
 * Función pura; la usa {@link CopilotStageRules}.
 */
final class CopilotCasesChecklist {

  /** Mínimo de casos del checklist de CASES. */
  static final int MIN_CASES = 3;
  /** Máximo de casos del checklist de CASES. */
  static final int MAX_CASES = 12;
  /** Mínimo de casos en sesiones con la política nueva. */
  static final int COVERED_CASES = 6;

  private CopilotCasesChecklist() {
  }

  /**
   * Ítems de CASES: cantidad, notas confirmadas y cobertura.
   * @param dimensions dimensiones de la rúbrica
   * @param cases casos del golden set
   * @param statuses estados de los casos por índice
   * @param newPolicy si exige cobertura completa
   * @return ítems del checklist de CASES
   */
  static List<Item> items(List<JsonNode> dimensions,
      List<JsonNode> cases, Map<Integer, CaseStatus> statuses, boolean newPolicy) {
    int count = cases.size();
    boolean countOk = count >= (newPolicy ? COVERED_CASES : MIN_CASES)
        && count <= MAX_CASES && (count < COVERED_CASES || covered(dimensions, cases));
    boolean confirmed = !cases.isEmpty() && allCases(cases,
        (index, golden) -> statusOf(statuses, index).status()
            == ReviewStatus.CONFIRMED && hasNotesFor(golden, dimensions));
    List<Item> items = new ArrayList<>();
    items.add(new Item(Code.CASES_COUNT, countOk, Map.of("count", count)));
    items.add(Item.of(Code.CASE_NOTES_CONFIRMED, confirmed));
    List<GoldenSetLevelCoverage.CriterionMissing> missing = coverage(dimensions, cases);
    if (count >= MIN_CASES && count < COVERED_CASES) {
      items.add(new Item(Code.LEVELS_INCOMPLETE, true, Map.of("details", missing)));
    } else if (count >= COVERED_CASES && !missing.isEmpty()) {
      items.add(new Item(Code.LEVELS_MISSING, false, Map.of("details", missing)));
    }
    return List.copyOf(items);
  }

  private static boolean covered(List<JsonNode> dimensions, List<JsonNode> cases) {
    return !dimensions.isEmpty() && coverage(dimensions, cases).isEmpty()
        && dimensions.stream().allMatch(d -> Arrays.stream(CopilotLevel.values())
            .allMatch(level -> d.path("levels").path(level.jsonKey())
                .path("reference_score").isIntegralNumber()));
  }

  private static List<GoldenSetLevelCoverage.CriterionMissing> coverage(
      List<JsonNode> dimensions, List<JsonNode> cases) {
    Map<String, List<Integer>> anchors = new HashMap<>();
    for (JsonNode dimension : dimensions) {
      anchors.put(dimension.path("key").asText(), scaleOf(dimension.path("levels")));
    }
    List<Map<String, Integer>> scores = new ArrayList<>();
    for (JsonNode golden : cases) {
      scores.add(scoresOf(golden, anchors.keySet()));
    }
    return GoldenSetLevelCoverage.missingByCriterion(scores, anchors);
  }

  /** @param levels {@code levels} de una dimensión de la rúbrica
   * @return las notas de referencia de los niveles que la tienen, en orden */
  private static List<Integer> scaleOf(JsonNode levels) {
    return Arrays.stream(CopilotLevel.values())
        .map(level -> levels.path(level.jsonKey()).path("reference_score"))
        .filter(JsonNode::isIntegralNumber)
        .map(JsonNode::intValue)
        .toList();
  }

  /** @param golden caso del golden set con {@code reference_scores}
   * @param keys claves de las dimensiones de la rúbrica
   * @return la nota del caso por clave, solo las que tienen número */
  private static Map<String, Integer> scoresOf(JsonNode golden, Set<String> keys) {
    Map<String, Integer> byKey = new HashMap<>();
    for (String key : keys) {
      JsonNode score = golden.path("reference_scores").path(key);
      if (score.isIntegralNumber()) {
        byKey.put(key, score.intValue());
      }
    }
    return byKey;
  }

  private static boolean hasNotesFor(JsonNode golden,
      List<JsonNode> dimensions) {
    JsonNode scores = golden.path("reference_scores");
    return dimensions.stream()
        .allMatch(d -> isNumber(scores.get(d.path("key").asText(""))));
  }

  private static boolean isNumber(JsonNode node) {
    return node != null && node.isNumber();
  }

  /**
   * Estado de un caso; sin registro figura por revisar y sin ensayo.
   *
   * @param statuses estados por índice
   * @param index posición del caso
   * @return el estado del caso
   */
  static CaseStatus statusOf(Map<Integer, CaseStatus> statuses,
      int index) {
    return statuses.getOrDefault(index, CaseStatus.initial(index));
  }

  /**
   * @param cases casos del bundle
   * @param check chequeo que debe cumplir cada caso
   * @return si todos los casos cumplen
   */
  static boolean allCases(List<JsonNode> cases, CaseCheck check) {
    for (int i = 0; i < cases.size(); i++) {
      if (!check.test(i, cases.get(i))) {
        return false;
      }
    }
    return true;
  }

  /** Chequeo de un caso por índice. */
  @FunctionalInterface
  interface CaseCheck {

    /**
     * @param index posición del caso
     * @param golden caso del bundle
     * @return si el caso cumple
     */
    boolean test(int index, JsonNode golden);
  }
}
