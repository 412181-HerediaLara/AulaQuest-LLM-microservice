package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rag;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagBenchmarkCase;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.UUID;

// Caso de prueba del benchmark RAG expuesto en snake_case (`//` por el límite
// de
// Javadoc de Checkstyle/PMD para records con muchos componentes).
public record RagBenchmarkCaseResponse(
    @JsonProperty("case_id") UUID caseId,
    @JsonProperty("course_cohort_id") UUID courseCohortId,
    @JsonProperty("query_text") String queryText,
    @JsonProperty("expected_document_id") UUID expectedDocumentId,
    @JsonProperty("expected_document_name") String expectedDocumentName,
    @JsonProperty("expected_page_number") Integer expectedPageNumber,
    @JsonProperty("expect_abstention") boolean expectAbstention,
    @JsonProperty("active") boolean active) {

  /** @param item caso de dominio
   * @return el DTO de frontera equivalente */
  public static RagBenchmarkCaseResponse from(RagBenchmarkCase item) {
    return new RagBenchmarkCaseResponse(
        item.id(),
        item.courseCohortId(),
        item.queryText(),
        item.expectedDocumentId(),
        item.expectedDocumentName(),
        item.expectedPageNumber(),
        item.expectAbstention(),
        item.active());
  }
}
