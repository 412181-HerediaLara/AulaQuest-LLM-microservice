package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rag;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicy;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;

/** Entrada HTTP para disparar una corrida de benchmarking RAG. Si {@code
 * min_score} se omite, se usa la política de respaldo vigente.
 * @param courseCohortId cohorte a evaluar
 * @param minScore umbral de similitud de la corrida, o {@code null}
 * @param topK fragmentos considerados de la corrida, o {@code null}
 * @param minChunks fragmentos mínimos de respaldo, o {@code null} */
public record ExecuteBenchmarkRequest(
    @NotNull @JsonProperty("course_cohort_id") UUID courseCohortId,
    @JsonProperty("min_score") Double minScore,
    @JsonProperty("top_k") Integer topK,
    @JsonProperty("min_chunks") Integer minChunks) {

  /** Fragmentos considerados por defecto (top_k histórico del chat RAG). */
  private static final int DEFAULT_TOP_K = 8;

  /** Fragmentos mínimos de respaldo por defecto. */
  private static final int DEFAULT_MIN_CHUNKS = 1;

  /** @return la política de respaldo de la corrida, o {@code null} para usar la
   *     vigente */
  public SupportPolicy toPolicy() {
    if (minScore == null) {
      return null;
    }
    return new SupportPolicy(
        minScore,
        topK == null ? DEFAULT_TOP_K : topK,
        minChunks == null ? DEFAULT_MIN_CHUNKS : minChunks);
  }
}
