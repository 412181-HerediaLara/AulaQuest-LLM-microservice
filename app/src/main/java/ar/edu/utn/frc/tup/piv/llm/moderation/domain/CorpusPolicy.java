package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

/** Política derivada del calibration set (MOD-H12): la severidad de cada
 * categoría, sacada de sus casos. Una categoría solo entra si es unánime.
 * @param severityByCategory categorías unánimes y su severidad
 * @param conflicts categorías cuyos casos no coinciden en la severidad
 * @param doubtfulRefs referencias de los casos dudosos, que no cuentan */
public record CorpusPolicy(
    Map<String, ModerationSeverity> severityByCategory,
    List<Conflict> conflicts,
    List<String> doubtfulRefs) {

  /** Cantidad de severidades distintas de una categoría unánime. */
  private static final int ONE_SEVERITY = 1;

  /** Compacto: copias inmutables. */
  public CorpusPolicy {
    severityByCategory = Map.copyOf(severityByCategory);
    conflicts = List.copyOf(conflicts);
    doubtfulRefs = List.copyOf(doubtfulRefs);
  }

  /** @param category categoría en conflicto
   * @param refsBySeverity referencias de los casos, por severidad */
  public record Conflict(String category, Map<ModerationSeverity, List<String>> refsBySeverity) {

    /** Compacto: copia inmutable. */
    public Conflict {
      refsBySeverity = Map.copyOf(refsBySeverity);
    }
  }

  /** Deriva la política. Un caso dudoso se lista pero no vota.
   * @param calibration casos del calibration set, nunca del golden
   * @return la política derivada y sus conflictos
   * @throws IllegalArgumentException si algún caso no es de calibración */
  public static CorpusPolicy derive(List<CorpusCase> calibration) {
    Map<String, Map<ModerationSeverity, List<String>>> votes = new TreeMap<>();
    List<String> doubtful = new ArrayList<>();
    for (CorpusCase one : calibration) {
      if (one.dataset() != CorpusDataset.CALIBRATION) {
        throw new IllegalArgumentException(
            "La política se deriva solo del calibration set: " + one.caseRef());
      }
      if (one.label().doubtful()) {
        doubtful.add(one.caseRef());
      } else {
        addVote(votes, one);
      }
    }
    Map<String, ModerationSeverity> unanimous = new LinkedHashMap<>();
    List<Conflict> conflicts = new ArrayList<>();
    votes.forEach((category, bySeverity) -> {
      if (bySeverity.size() == ONE_SEVERITY) {
        unanimous.put(category, bySeverity.keySet().iterator().next());
      } else {
        conflicts.add(new Conflict(category, bySeverity));
      }
    });
    doubtful.sort(Comparator.naturalOrder());
    return new CorpusPolicy(unanimous, conflicts, doubtful);
  }

  private static void addVote(
      Map<String, Map<ModerationSeverity, List<String>>> votes, CorpusCase one) {
    votes.computeIfAbsent(one.label().category(), k -> new EnumMap<>(ModerationSeverity.class))
        .computeIfAbsent(one.label().severity(), k -> new ArrayList<>())
        .add(one.caseRef());
  }

  /** @return hash del mapa categoría → severidad; cambia solo si cambia el mapa */
  public String hash() {
    return Digests.sha256(new TreeMap<>(severityByCategory).entrySet().stream()
        .map(e -> e.getKey() + "=" + e.getValue()).collect(Collectors.joining("\n")));
  }

  /** @return true si todas las categorías con casos son unánimes */
  public boolean isUnanimous() {
    return conflicts.isEmpty();
  }
}
