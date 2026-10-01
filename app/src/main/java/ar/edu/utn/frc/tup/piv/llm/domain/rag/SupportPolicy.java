package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.util.Comparator;
import java.util.List;

/** Regla de respaldo del RAG (LLM-EP09-H04): el asistente solo responde si
 * entre los {@code topK} fragmentos mejor puntuados hay al menos
 * {@code minChunks} con similitud {@code >= minScore}; si no, se abstiene. El
 * borde es inclusivo, mismo criterio que el filtro de {@code RagQueryService}.
 * Regla pura de dominio: los valores llegan por parámetro (la configuración es
 * otra tarea).
 * @param minScore similitud mínima (coseno, en [-1, 1]) para que un fragmento cuente
 * @param topK cantidad de fragmentos mejor puntuados que se consideran (>= 1)
 * @param minChunks fragmentos sobre el umbral que hacen falta (entre 1 y {@code topK}) */
public record SupportPolicy(double minScore, int topK, int minChunks) {
  /** Similitud coseno mínima posible. */
  private static final double MIN_SIMILARITY = -1.0;

  /** Similitud coseno máxima posible. */
  private static final double MAX_SIMILARITY = 1.0;

  /** Valida las invariantes de la política.
   * @throws IllegalArgumentException si algún valor queda fuera de rango */
  public SupportPolicy {
    if (!Double.isFinite(minScore) || minScore < MIN_SIMILARITY || minScore > MAX_SIMILARITY) {
      throw new IllegalArgumentException(
          "minScore debe ser una similitud coseno entre -1 y 1: " + minScore);
    }
    if (topK < 1) {
      throw new IllegalArgumentException("topK debe ser >= 1: " + topK);
    }
    if (minChunks < 1 || minChunks > topK) {
      throw new IllegalArgumentException(
          "minChunks debe estar entre 1 y topK (" + topK + "): " + minChunks);
    }
  }

  /** Evalúa si los fragmentos recuperados respaldan una respuesta. No asume
   * que lleguen ordenados: toma los {@code topK} de mayor puntaje. Un puntaje
   * {@code NaN} se descarta antes de ordenar: ni respalda ni ocupa un lugar del
   * top-K.
   * @param results fragmentos recuperados con su similitud; {@code null} equivale a vacío
   * @return {@link SupportAssessment.Supported} con la evidencia, o
   *     {@link SupportAssessment.InsufficientSupport} si no alcanza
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
