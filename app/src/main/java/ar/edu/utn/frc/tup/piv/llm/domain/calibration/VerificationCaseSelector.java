package ar.edu.utn.frc.tup.piv.llm.domain.calibration;

import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationLevels;
import ar.edu.utn.frc.tup.piv.llm.domain.authoring.GoldenSetLevelCoverage;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Reparte los lugares de una calibración entre los casos que ya tiene su
 * golden set y los que el docente resolvió. Entran primero los más recientes.
 * Desde seis casos cada criterio necesita dos casos por nivel, medidos con
 * las anclas de ese criterio (decisión 13): si falta alguno se cambia el
 * candidato más viejo que sobra por uno de ese nivel. Los casos que ya
 * estaban nunca se sacan: siguen en el examen y tienen que seguir aprobando. */
public final class VerificationCaseSelector {
  /** Máximo de casos de una calibración. */
  public static final int MAX_CASES = 12;
  /** Niveles de ancla: bajo, medio y alto. */
  private static final int LEVELS = 3;

  private VerificationCaseSelector() { }

  /** @param attemptId intento resuelto de origen
   * @param scores nota aprobada por el docente, por clave de dimensión */
  public record Candidate(UUID attemptId, Map<String, Integer> scores) {
    /** Copia defensiva de la nota. */
    public Candidate {
      scores = Map.copyOf(scores);
    }
  }

  /** Un criterio con menos casos de los necesarios en un nivel.
   * @param criterion clave del criterio
   * @param level nivel sin cubrir: 0 bajo, 1 medio, 2 alto */
  private record Gap(String criterion, int level) { }

  /** @param existing nota de referencia de cada caso que el golden set ya tiene
   * @param newestFirst candidatos válidos y ausentes, el más reciente primero
   * @param anchors puntajes de ancla de cada criterio, en orden ascendente
   * @return los candidatos que entran, el más reciente primero */
  public static List<Candidate> select(
      List<Map<String, Integer>> existing, List<Candidate> newestFirst, Map<String, List<Integer>> anchors) {
    int slots = MAX_CASES - existing.size();
    if (slots <= 0 || newestFirst.isEmpty()) {
      return List.of();
    }
    List<Candidate> chosen = new ArrayList<>(newestFirst.subList(0, Math.min(slots, newestFirst.size())));
    if (!GoldenSetLevelCoverage.enforced(existing.size() + chosen.size())
        || covered(existing, chosen, anchors)) {
      return List.copyOf(chosen);
    }
    List<Candidate> spare = new ArrayList<>(newestFirst.subList(chosen.size(), newestFirst.size()));
    swapForMissingLevels(existing, chosen, spare, anchors);
    if (covered(existing, chosen, anchors)) {
      return List.copyOf(chosen);
    }
    int free = Math.max(0, GoldenSetLevelCoverage.FREE_CASES - existing.size());
    return List.copyOf(newestFirst.subList(0, Math.min(free, newestFirst.size())));
  }

  private static void swapForMissingLevels(List<Map<String, Integer>> existing, List<Candidate> chosen,
      List<Candidate> spare, Map<String, List<Integer>> anchors) {
    int limit = spare.size();
    for (int swap = 0; swap < limit; swap++) {
      Gap gap = firstGap(allScores(existing, chosen), anchors);
      if (gap == null) {
        return;
      }
      Candidate incoming = firstAt(spare, gap, anchors);
      int outgoing = oldestRedundant(existing, chosen, anchors);
      if (incoming == null || outgoing < 0) {
        return;
      }
      chosen.set(outgoing, incoming);
      spare.remove(incoming);
    }
  }

  private static Candidate firstAt(List<Candidate> candidates, Gap gap, Map<String, List<Integer>> anchors) {
    return candidates.stream()
        .filter(candidate -> levelOf(candidate.scores(), gap.criterion(), anchors) == gap.level())
        .findFirst().orElse(null);
  }

  // El candidato más viejo cuyos niveles tienen todos más de dos casos: sacarlo
  // no destapa ningún nivel.
  private static int oldestRedundant(
      List<Map<String, Integer>> existing, List<Candidate> chosen, Map<String, List<Integer>> anchors) {
    List<Map<String, Integer>> all = allScores(existing, chosen);
    for (int index = chosen.size() - 1; index >= 0; index--) {
      if (removable(chosen.get(index), all, anchors)) {
        return index;
      }
    }
    return -1;
  }

  private static boolean removable(Candidate candidate, List<Map<String, Integer>> all,
      Map<String, List<Integer>> anchors) {
    for (String criterion : anchors.keySet()) {
      int level = levelOf(candidate.scores(), criterion, anchors);
      if (level >= 0 && count(all, criterion, level, anchors) <= GoldenSetLevelCoverage.REQUIRED_PER_LEVEL) {
        return false;
      }
    }
    return true;
  }

  private static int count(List<Map<String, Integer>> all, String criterion, int level,
      Map<String, List<Integer>> anchors) {
    return (int) all.stream().filter(scores -> levelOf(scores, criterion, anchors) == level).count();
  }

  private static Gap firstGap(List<Map<String, Integer>> all, Map<String, List<Integer>> anchors) {
    for (String criterion : anchors.keySet()) {
      for (int level = 0; level < LEVELS; level++) {
        if (count(all, criterion, level, anchors) < GoldenSetLevelCoverage.REQUIRED_PER_LEVEL) {
          return new Gap(criterion, level);
        }
      }
    }
    return null;
  }

  private static boolean covered(
      List<Map<String, Integer>> existing, List<Candidate> chosen, Map<String, List<Integer>> anchors) {
    return GoldenSetLevelCoverage.missingByCriterion(allScores(existing, chosen), anchors).isEmpty();
  }

  // Nivel (0 bajo, 1 medio, 2 alto) de una nota según las anclas de su criterio;
  // -1 si la nota o la escala no están.
  private static int levelOf(Map<String, Integer> scores, String criterion, Map<String, List<Integer>> anchors) {
    Integer score = scores.get(criterion);
    List<Integer> scale = anchors.get(criterion);
    if (score == null || scale == null || scale.size() != LEVELS) {
      return -1;
    }
    return CalibrationLevels.levelOf(score, scale.stream().sorted().toList());
  }

  private static List<Map<String, Integer>> allScores(List<Map<String, Integer>> existing, List<Candidate> chosen) {
    List<Map<String, Integer>> all = new ArrayList<>(existing);
    chosen.forEach(candidate -> all.add(candidate.scores()));
    return all;
  }
}
