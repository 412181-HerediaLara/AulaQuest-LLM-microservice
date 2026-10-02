package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.util.Comparator;
import java.util.List;

/** Regla de respaldo RAG: responde solo si dentro
 * de los {@code topK} fragmentos con mayor similitud,
 * al menos {@code minChunks} superan {@code minScore}.
 * @param minScore similitud mínima requerida
 * @param topK fragmentos considerados (>= 1)
 * @param minChunks requeridos para responder */
public record SupportPolicy(double minScore, int topK, int minChunks) {
  /** Similitud coseno mínima posible. */
  private static final double MIN_SIMILARITY = -1.0;

  /** Similitud coseno máxima posible. */
  private static final double MAX_SIMILARITY = 1.0;

  /** Cantidad mínima de fragmentos a considerar. */
  private static final int MIN_TOP_K = 1;

  /** Cantidad mínima de fragmentos que deben superar el umbral. */
  private static final int MIN_CHUNKS = 1;

  /** Valida las invariantes de la política.
   * @throws IllegalArgumentException si algún valor queda fuera de rango */
  public SupportPolicy {
    if (!Double.isFinite(minScore) || minScore < MIN_SIMILARITY || minScore > MAX_SIMILARITY) {
      throw new IllegalArgumentException(
          "minScore debe ser una similitud coseno entre -1 y 1: " + minScore);
    }
    if (topK < MIN_TOP_K) {
      throw new IllegalArgumentException("topK debe ser >= 1: " + topK);
    }
    if (minChunks < MIN_CHUNKS || minChunks > topK) {
      throw new IllegalArgumentException(
          "minChunks debe estar entre 1 y topK (" + topK + "): " + minChunks);
    }
  }

  /** Evalúa si los fragmentos recuperados respaldan una respuesta. No asume que
   * lleguen ordenados: toma los {@code topK} de mayor puntaje. Un puntaje
   * {@code NaN} se descarta antes de ordenar: ni respalda ni ocupa lugar.
   * @param results fragmentos recuperados; {@code null} equivale a vacío
   * @return la evidencia reunida, o el veredicto de apoyo insuficiente
   * @throws NullPointerException si la lista contiene elementos {@code null} */
  public SupportAssessment evaluate(List<DocumentChunk> results) {
    List<DocumentChunk> candidates = results == null ? List.of() : List.copyOf(results);
    List<DocumentChunk> evidence =
        candidates.stream()
            .filter(chunk -> !Double.isNaN(chunk.similarityScore()))
            .sorted(Comparator.comparingDouble(DocumentChunk::similarityScore).reversed())
            .limit(topK)
            .filter(chunk -> chunk.similarityScore() >= minScore)
            .toList();
    if (evidence.size() >= minChunks) {
      return new SupportAssessment.Supported(evidence);
    }
    return new SupportAssessment.InsufficientSupport(evidence.size(), minChunks);
  }

  /** Atajo para quien solo necesita el veredicto.
   * @param results fragmentos recuperados con su similitud
   * @return {@code true} si el material respalda la respuesta */
  public boolean supports(List<DocumentChunk> results) {
    return evaluate(results).supported();
  }
}
