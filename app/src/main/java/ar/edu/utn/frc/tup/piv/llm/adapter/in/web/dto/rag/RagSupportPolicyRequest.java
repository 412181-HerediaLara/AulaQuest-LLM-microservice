package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rag;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicy;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotNull;

/** Frontera HTTP de entrada en snake_case para reemplazar la política de
 * respaldo; espejo de {@code RagSupportPolicyInput}. {@code excludeSuspectChunks}
 * es opcional: si falta, se conserva el valor vigente. */
public record RagSupportPolicyRequest(
    @NotNull @JsonProperty("min_score") Double minScore,
    @NotNull @JsonProperty("top_k") Integer topK,
    @NotNull @JsonProperty("min_chunks") Integer minChunks,
    @JsonProperty("exclude_suspect_chunks") Boolean excludeSuspectChunks) {

  /** @return la política de dominio con los valores ya validados por Bean Validation. */
  public SupportPolicy toPolicy() {
    return new SupportPolicy(minScore, topK, minChunks);
  }
}
