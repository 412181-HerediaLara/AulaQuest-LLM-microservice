package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;

/** Reparte la evidencia entre las fuentes que eligió el alumno (SDD 23):
 * cada fuente con material sobre el umbral aporta un mínimo de fragmentos,
 * con su prosa primero, antes de completar por relevancia. Con una sola
 * fuente el resultado es el mismo que cortar los {@code topK} primeros. */
public final class SourceBalancedSelection {
  /** Tope mínimo permitido para {@code maxEvidence}. */
  private static final int MIN_MAX_EVIDENCE = 1;
  /** Hasta esta cantidad de fuentes con material no se aplica cupo. */
  private static final int SINGLE_SOURCE = 1;

  private SourceBalancedSelection() { }

  /** Topes del reparto.
   *
   * @param floor fragmentos mínimos por fuente con material
   * @param maxEvidence tope de la evidencia cuando el cupo pasa de {@code topK} */
  public record Limits(int floor, int maxEvidence) {
    /** Valida que los topes tengan sentido. */
    public Limits {
      if (floor < 0) {
        throw new IllegalArgumentException("floor debe ser >= 0: " + floor);
      }
      if (maxEvidence < MIN_MAX_EVIDENCE) {
        throw new IllegalArgumentException("maxEvidence debe ser >= 1: " + maxEvidence);
      }
    }
  }

  /** Lo elegido y el presupuesto con el que se eligió.
   *
   * @param chunks fragmentos elegidos, en el orden del re-ranking
   * @param budget cuántos fragmentos se podían elegir */
  public record Selection(List<DocumentChunk> chunks, int budget) {
    /** Copia defensiva. */
    public Selection {
      chunks = List.copyOf(chunks);
    }

    /** @param policy política vigente
     * @return la misma política con el presupuesto como {@code topK}, para
     *     evaluar el respaldo sin recortar el cupo */
    public SupportPolicy policyFor(SupportPolicy policy) {
      return new SupportPolicy(policy.minScore(), budget, policy.minChunks());
    }
  }

  /** @param reranked candidatos ya re-rankeados, del más al menos relevante
   * @param policy umbral y {@code topK} vigentes
   * @param limits cupo por fuente y tope
   * @return los fragmentos sobre el umbral repartidos entre las fuentes */
  public static Selection select(List<DocumentChunk> reranked, SupportPolicy policy, Limits limits) {
    List<DocumentChunk> eligible = reranked == null ? List.of() : reranked.stream()
        .filter(chunk -> chunk.similarityScore() >= policy.minScore())
        .toList();
    Map<UUID, List<Integer>> bySource = groupBySource(eligible);
    // Con una sola fuente con material no hay nada que repartir: el corte es el
    // de siempre, topK por re-ranking. Si se aplicara el cupo, la prosa de más
    // abajo —pero sobre minScore— entraría y desplazaría a un fragmento mejor
    // rankeado, que es justo lo que AC3 prohíbe.
    if (bySource.size() <= SINGLE_SOURCE) {
      int legacy = policy.topK();
      return new Selection(eligible.stream().limit(legacy).toList(), legacy);
    }
    // Dentro del cupo de cada fuente va primero su prosa: una tabla o una figura
    // suelta no le alcanza al modelo para explicar el tema de esa fuente. Las
    // demás pueden entrar igual en el relleno.
    bySource.values().forEach(positions ->
        positions.sort(Comparator.comparingInt((Integer i) -> SupportPolicy.pageTypeRank(eligible.get(i)))
            .thenComparingInt(i -> i)));
    int budget = budget(policy.topK(), limits, bySource.size());
    return new Selection(selectBalanced(eligible, bySource, limits.floor(), budget), budget);
  }

  private static Map<UUID, List<Integer>> groupBySource(List<DocumentChunk> eligible) {
    Map<UUID, List<Integer>> bySource = new LinkedHashMap<>();
    IntStream.range(0, eligible.size())
        .forEach(i -> bySource.computeIfAbsent(eligible.get(i).documentId(), key -> new ArrayList<>()).add(i));
    return bySource;
  }

  private static List<DocumentChunk> selectBalanced(
      List<DocumentChunk> eligible, Map<UUID, List<Integer>> bySource, int floor, int budget) {
    boolean[] taken = new boolean[eligible.size()];
    int count = 0;
    for (int round = 0; round < floor; round++) {
      for (List<Integer> positions : bySource.values()) {
        if (count < budget && round < positions.size()) {
          taken[positions.get(round)] = true;
          count++;
        }
      }
    }
    for (int i = 0; i < eligible.size() && count < budget; i++) {
      if (!taken[i]) {
        taken[i] = true;
        count++;
      }
    }
    return IntStream.range(0, eligible.size())
        .filter(i -> taken[i])
        .mapToObj(eligible::get)
        .toList();
  }

  /** Ordena por similitud y alterna las fuentes: el primero de cada una, luego
   * el segundo de cada una, y así. Los primeros fragmentos representan a
   * fuentes distintas.
   * @param chunks fragmentos cercanos, sin NaN
   * @return los mismos fragmentos, intercalados por fuente */
  public static List<DocumentChunk> interleaveBySource(List<DocumentChunk> chunks) {
    Map<UUID, List<DocumentChunk>> bySource = new LinkedHashMap<>();
    chunks.stream()
        .sorted(Comparator.comparingDouble(DocumentChunk::similarityScore).reversed())
        .forEach(chunk -> bySource.computeIfAbsent(chunk.documentId(), key -> new ArrayList<>()).add(chunk));
    List<DocumentChunk> interleaved = new ArrayList<>(chunks.size());
    for (int round = 0; interleaved.size() < chunks.size(); round++) {
      for (List<DocumentChunk> group : bySource.values()) {
        if (round < group.size()) {
          interleaved.add(group.get(round));
        }
      }
    }
    return interleaved;
  }

  // Nunca menos que topK: el cupo solo agranda la evidencia cuando hay varias
  // fuentes, y el tope no recorta un topK que el ADMIN fijó más alto.
  private static int budget(int topK, Limits limits, int sources) {
    int wanted = Math.max(topK, limits.floor() * sources);
    return Math.min(wanted, Math.max(topK, limits.maxEvidence()));
  }
}
