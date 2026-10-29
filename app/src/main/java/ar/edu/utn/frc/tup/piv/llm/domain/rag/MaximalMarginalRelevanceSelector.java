package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.ToDoubleFunction;

/** Selección de fragmentos con Maximal Marginal Relevance (MMR) en dominio puro
 * (SDD 09, D3-D4). Balancea la relevancia semántica respecto a la consulta con la
 * diversidad entre documentos y páginas para evitar concentrar las citas en un
 * único archivo o sección. */
public final class MaximalMarginalRelevanceSelector {

  /** Ponderación por defecto de la relevancia frente a la diversidad (0,75). */
  public static final double DEFAULT_LAMBDA = 0.75;

  /** Penalización base de redundancia para fragmentos del mismo documento. */
  private static final double SAME_DOC_BASE_REDUNDANCY = 0.5;

  /** Ponderación del solapamiento de términos en el mismo documento. */
  private static final double SAME_DOC_JACCARD_WEIGHT = 0.5;

  private MaximalMarginalRelevanceSelector() { }

  /** Selecciona hasta {@code targetCount} fragmentos aplicando MMR con el
   * factor de balance por defecto y la similitud vectorial como relevancia.
   * @param candidates lista de fragmentos candidatos
   * @param targetCount cantidad máxima de fragmentos a seleccionar
   * @return lista de fragmentos seleccionados */
  public static List<DocumentChunk> select(List<DocumentChunk> candidates, int targetCount) {
    return select(candidates, targetCount, DEFAULT_LAMBDA, DocumentChunk::similarityScore);
  }

  /** Selecciona hasta {@code targetCount} fragmentos aplicando MMR con un
   * parámetro {@code lambda} específico y la similitud vectorial como relevancia.
   * @param candidates lista de fragmentos candidatos
   * @param targetCount cantidad máxima de fragmentos a seleccionar
   * @param lambda ponderación de relevancia en {@code [0.0, 1.0]}
   * @return lista de fragmentos seleccionados ordenados por turno de selección */
  public static List<DocumentChunk> select(
      List<DocumentChunk> candidates, int targetCount, double lambda) {
    return select(candidates, targetCount, lambda, DocumentChunk::similarityScore);
  }

  /** Selecciona con una relevancia propia (el score del re-ranking) y el
   * balance por defecto (SDD 09, D4).
   * @param candidates lista de fragmentos candidatos
   * @param targetCount cantidad máxima de fragmentos a seleccionar
   * @param relevance función que puntúa la relevancia de cada fragmento
   * @return fragmentos seleccionados en orden de selección */
  public static List<DocumentChunk> select(
      List<DocumentChunk> candidates, int targetCount, ToDoubleFunction<DocumentChunk> relevance) {
    return select(candidates, targetCount, DEFAULT_LAMBDA, relevance);
  }

  /** @param candidates lista de fragmentos candidatos
   * @param targetCount cantidad máxima de fragmentos a seleccionar
   * @param lambda ponderación de relevancia en {@code [0.0, 1.0]}
   * @param relevance función de relevancia; {@code null} usa la similitud
   * @return lista de fragmentos seleccionados ordenados por turno de selección */
  public static List<DocumentChunk> select(
      List<DocumentChunk> candidates, int targetCount, double lambda,
      ToDoubleFunction<DocumentChunk> relevance) {
    if (candidates == null || candidates.isEmpty() || targetCount <= 0) {
      return List.of();
    }
    ToDoubleFunction<DocumentChunk> score =
        relevance == null ? DocumentChunk::similarityScore : relevance;
    double effectiveLambda = Math.max(0.0, Math.min(1.0, lambda));
    int limit = Math.min(candidates.size(), targetCount);
    List<DocumentChunk> pool = new ArrayList<>(candidates);
    List<DocumentChunk> selected = new ArrayList<>(limit);
    selected.add(takeMostRelevant(pool, score));

    while (selected.size() < limit && !pool.isEmpty()) {
      DocumentChunk nextBest = mostDiverse(pool, selected, score, effectiveLambda);
      if (nextBest == null) {
        break;
      }
      selected.add(nextBest);
      pool.remove(nextBest);
    }
    return selected;
  }

  /** Extrae del pool el fragmento de mayor relevancia.
   * @param pool candidatos restantes, mutado
   * @param score función de relevancia
   * @return el fragmento elegido como semilla de MMR */
  private static DocumentChunk takeMostRelevant(
      List<DocumentChunk> pool, ToDoubleFunction<DocumentChunk> score) {
    DocumentChunk best = pool.get(0);
    for (DocumentChunk chunk : pool) {
      if (score.applyAsDouble(chunk) > score.applyAsDouble(best)) {
        best = chunk;
      }
    }
    pool.remove(best);
    return best;
  }

  /** @param pool candidatos restantes
   * @param selected fragmentos ya elegidos
   * @param score función de relevancia
   * @param lambda ponderación de relevancia
   * @return el candidato de mayor score MMR, o {@code null} si no hay pool */
  private static DocumentChunk mostDiverse(
      List<DocumentChunk> pool,
      List<DocumentChunk> selected,
      ToDoubleFunction<DocumentChunk> score,
      double lambda) {
    DocumentChunk nextBest = null;
    double bestMmr = Double.NEGATIVE_INFINITY;
    for (DocumentChunk candidate : pool) {
      double mmrScore = (lambda * score.applyAsDouble(candidate))
          - ((1.0 - lambda) * maxRedundancy(candidate, selected));
      if (mmrScore > bestMmr) {
        bestMmr = mmrScore;
        nextBest = candidate;
      }
    }
    return nextBest;
  }

  private static double maxRedundancy(DocumentChunk candidate, List<DocumentChunk> selected) {
    double max = 0.0;
    for (DocumentChunk current : selected) {
      double sim = redundancyBetween(candidate, current);
      if (sim > max) {
        max = sim;
      }
    }
    return max;
  }

  private static double redundancyBetween(DocumentChunk candidate, DocumentChunk current) {
    if (Objects.equals(candidate.documentId(), current.documentId())) {
      if (candidate.pageNumber() == current.pageNumber()) {
        return 1.0;
      }
      return SAME_DOC_BASE_REDUNDANCY
          + (SAME_DOC_JACCARD_WEIGHT * jaccard(candidate.contentText(), current.contentText()));
    }
    return jaccard(candidate.contentText(), current.contentText());
  }

  private static double jaccard(String left, String right) {
    if (left == null || right == null || left.isBlank() || right.isBlank()) {
      return 0.0;
    }
    Set<String> wordsLeft = new HashSet<>(ExcerptBlocks.words(left));
    Set<String> wordsRight = new HashSet<>(ExcerptBlocks.words(right));
    if (wordsLeft.isEmpty() || wordsRight.isEmpty()) {
      return 0.0;
    }
    Set<String> intersection = new HashSet<>(wordsLeft);
    intersection.retainAll(wordsRight);
    Set<String> union = new HashSet<>(wordsLeft);
    union.addAll(wordsRight);
    return union.isEmpty() ? 0.0 : (double) intersection.size() / union.size();
  }
}
