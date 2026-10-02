package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.util.Comparator;
import java.util.List;

/** Respaldo RAG (LLM-EP09-H04): responde con minChunks dentro de topK sobre
 * minScore inclusivo; de lo contrario, se abstiene. Valores por parámetro.
 * La comparación >= coincide con el filtro de {@code RagQueryService}.
 * @param minScore similitud coseno mínima inclusiva, en [-1, 1]
 * @param topK cantidad de mejores fragmentos considerados (>= 1)
 * @param minChunks fragmentos necesarios, entre 1 y {@code topK} */
public record SupportPolicy(double minScore, int topK, int minChunks) {
  /** Similitud coseno mínima posible. */
  private static final double MIN_SIMILARITY = -1.0;

  /** Similitud coseno máxima posible. */
  private static final double MAX_SIMILARITY = 1.0;

  /** Cantidad mínima de fragmentos considerados por la política. */
  private static final int MIN_TOP_K = 1;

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
    if (minChunks < 1 || minChunks > topK) {
      throw new IllegalArgumentException(
          "minChunks debe estar entre 1 y topK (" + topK + "): " + minChunks);
    }
  }

  /** Evalúa los topK de mayor puntaje, descartando NaN antes de ordenarlos.
   * @param results fragmentos y similitud; {@code null} equivale a vacío
   * @return Supported con evidencia, o InsufficientSupport si no alcanza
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
