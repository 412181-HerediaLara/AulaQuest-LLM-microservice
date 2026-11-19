package ar.edu.utn.frc.tup.piv.llm.domain.calibration;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.GoldenSetLevelCoverage;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Reparte los {@value #MAX_CASES} lugares de una calibración entre los casos
 * que ya tiene su golden set (los del docente y los candidatos que entraron
 * antes) y los casos que el docente resolvió desde la última vez. Los más
 * recientes entran primero; con más de {@value GoldenSetLevelCoverage#FREE_CASES} casos hace falta al menos uno
 * por nivel (D5): si el reparto no lo cubre, se cambia el candidato más viejo
 * por uno del nivel que falta y, si no alcanza, se agregan solo los que no
 * obligan a cubrir niveles. Los casos que ya estaban nunca se sacan: así los
 * casos resueltos antes siguen en el examen y tienen que seguir aprobando. */
public final class VerificationCaseSelector {
  /** Máximo de casos de una calibración. */
  public static final int MAX_CASES = 12;

  private VerificationCaseSelector() { }

  /** @param attemptId intento resuelto de origen
   * @param scores nota aprobada por el docente, por clave de dimensión */
  public record Candidate(UUID attemptId, Map<String, Integer> scores) {
    /** Copia defensiva de la nota. */
    public Candidate {
      scores = Map.copyOf(scores);
    }
  }

  /** @param existing nota de referencia de cada caso que el golden set ya tiene
   * @param newestFirst candidatos válidos y todavía ausentes, el más reciente primero
   * @param anchors puntajes de ancla de cada dimensión de la rúbrica
   * @return los candidatos que entran, el más reciente primero */
  public static List<Candidate> select(
      List<Map<String, Integer>> existing, List<Candidate> newestFirst, List<List<Integer>> anchors) {
    int slots = MAX_CASES - existing.size();
    if (slots <= 0 || newestFirst.isEmpty()) {
      return List.of();
    }
    List<Candidate> chosen = new ArrayList<>(newestFirst.subList(0, Math.min(slots, newestFirst.size())));
    if (existing.size() + chosen.size() <= GoldenSetLevelCoverage.FREE_CASES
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
      List<Candidate> spare, List<List<Integer>> anchors) {
    for (int level = 0; level < 3; level++) {
      if (!missing(existing, chosen, anchors).contains(level)) {
        continue;
      }
      Candidate incoming = firstAt(spare, level, anchors);
      int outgoing = oldestRedundant(existing, chosen, anchors);
      if (incoming == null || outgoing < 0) {
        return;
      }
      chosen.set(outgoing, incoming);
      spare.remove(incoming);
    }
  }

  private static Candidate firstAt(List<Candidate> candidates, int level, List<List<Integer>> anchors) {
    return candidates.stream()
        .filter(candidate -> GoldenSetLevelCoverage.levelOf(candidate.scores(), anchors) == level)
        .findFirst().orElse(null);
  }

  // El candidato elegido más viejo cuyo nivel tiene otro caso: sacarlo no destapa un nivel.
  private static int oldestRedundant(
      List<Map<String, Integer>> existing, List<Candidate> chosen, List<List<Integer>> anchors) {
    for (int i = chosen.size() - 1; i >= 0; i--) {
      int level = GoldenSetLevelCoverage.levelOf(chosen.get(i).scores(), anchors);
      if (count(existing, chosen, level, anchors) > 1) {
        return i;
      }
    }
    return -1;
  }

  private static int count(
      List<Map<String, Integer>> existing, List<Candidate> chosen, int level, List<List<Integer>> anchors) {
    return (int) allScores(existing, chosen).stream()
        .filter(scores -> GoldenSetLevelCoverage.levelOf(scores, anchors) == level).count();
  }

  private static List<Integer> missing(
      List<Map<String, Integer>> existing, List<Candidate> chosen, List<List<Integer>> anchors) {
    List<Map<String, Integer>> all = allScores(existing, chosen);
    List<Integer> missing = new ArrayList<>();
    for (int level = 0; level < 3; level++) {
      int current = level;
      if (all.stream().noneMatch(scores -> GoldenSetLevelCoverage.levelOf(scores, anchors) == current)) {
        missing.add(level);
      }
    }
    return missing;
  }

  private static boolean covered(
      List<Map<String, Integer>> existing, List<Candidate> chosen, List<List<Integer>> anchors) {
    return GoldenSetLevelCoverage.missing(allScores(existing, chosen), anchors).isEmpty();
  }

  private static List<Map<String, Integer>> allScores(List<Map<String, Integer>> existing, List<Candidate> chosen) {
    List<Map<String, Integer>> all = new ArrayList<>(existing);
    chosen.forEach(candidate -> all.add(candidate.scores()));
    return all;
  }
}
