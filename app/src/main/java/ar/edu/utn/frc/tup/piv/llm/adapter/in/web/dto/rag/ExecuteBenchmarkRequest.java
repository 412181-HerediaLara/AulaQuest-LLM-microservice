package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rag;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicy;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.AssertTrue;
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
    return SupportPolicyInput.policy(
        minScore,
        topK == null ? DEFAULT_TOP_K : topK,
        minChunks == null ? DEFAULT_MIN_CHUNKS : minChunks);
  }

  /** Indica si los parámetros de política son coherentes: {@code top_k} y
   * {@code min_chunks} solo tienen efecto junto a {@code min_score}, por lo que
   * enviarlos sin {@code min_score} es una entrada inválida. Es una regla de
   * validación derivada, no un campo del contrato HTTP (de ahí {@code @JsonIgnore}).
   * @return {@code true} si la corrida puede evaluar una política o usar la
   *     vigente */
  @JsonIgnore
  @AssertTrue(message = "top_k y min_chunks requieren min_score")
  public boolean isPolicyCoherent() {
    return minScore != null || (topK == null && minChunks == null);
  }
}
