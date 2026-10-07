package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rag;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagBenchmarkCase;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.UUID;

/** @param courseCohortId cohorte del corpus
 * @param queryText consulta de prueba
 * @param expectedDocumentId documento esperado, o {@code null}
 * @param expectedDocumentName nombre de la fuente esperada, o {@code null}
 * @param expectedPageNumber página esperada, o {@code null}
 * @param expectAbstention {@code true} si busca forzar una abstención */
public record CreateBenchmarkCaseRequest(
    @NotNull @JsonProperty("course_cohort_id") UUID courseCohortId,
    @NotBlank @Size(max = CreateBenchmarkCaseRequest.MAX_QUERY_LENGTH) @JsonProperty("query_text") String queryText,
    @JsonProperty("expected_document_id") UUID expectedDocumentId,
    @JsonProperty("expected_document_name") String expectedDocumentName,
    @JsonProperty("expected_page_number") Integer expectedPageNumber,
    @JsonProperty("expect_abstention") boolean expectAbstention) {

  /** Largo máximo de {@code query_text}: mantiene la fila dentro del límite del
   * índice único (cohorte, consulta) de PostgreSQL. */
  public static final int MAX_QUERY_LENGTH = 500;

  /** @return {@code true} si hay fuente esperada o la abstención es explícita */
  @AssertTrue(message = "Debe especificarse documento esperado o expect_abstention = true")
  @JsonIgnore
  public boolean isExpectationCoherent() {
    return expectAbstention
        || expectedDocumentId != null
        || (expectedDocumentName != null && !expectedDocumentName.isBlank());
  }

  /** @return el caso de dominio ya validado por Bean Validation */
  public RagBenchmarkCase toCase() {
    return new RagBenchmarkCase(
        UUID.randomUUID(),
        courseCohortId,
        queryText,
        expectedDocumentId,
        expectedDocumentName,
        expectedPageNumber,
        expectAbstention,
        true);
  }
}
