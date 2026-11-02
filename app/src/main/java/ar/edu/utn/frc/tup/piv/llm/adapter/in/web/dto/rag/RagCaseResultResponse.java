package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rag;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagCaseResult;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.UUID;

// Resultado de un caso evaluado en una corrida de benchmark RAG (snake_case;
// `//` por el límite de Javadoc de Checkstyle/PMD para records con muchos
// campos).
public record RagCaseResultResponse(
    @JsonProperty("case_id") UUID caseId,
    @JsonProperty("query_text") String queryText,
    @JsonProperty("success") boolean success,
    @JsonProperty("rank_found") int rankFound,
    @JsonProperty("abstained") boolean abstained,
    @JsonProperty("cross_cohort_violation") boolean crossCohortViolation,
    @JsonProperty("retrieved_chunk_ids") List<UUID> retrievedChunkIds) {

  /** @param result resultado de dominio
   * @return el DTO de frontera equivalente */
  public static RagCaseResultResponse from(RagCaseResult result) {
    return new RagCaseResultResponse(
        result.caseId(),
        result.queryText(),
        result.success(),
        result.rankFound(),
        result.abstained(),
        result.crossCohortViolation(),
        result.retrievedChunkIds());
  }
}
