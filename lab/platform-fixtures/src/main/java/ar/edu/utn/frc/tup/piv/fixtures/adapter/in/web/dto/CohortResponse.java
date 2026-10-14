package ar.edu.utn.frc.tup.piv.fixtures.adapter.in.web.dto;

import ar.edu.utn.frc.tup.piv.fixtures.domain.model.CohortSummary;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.UUID;

public record CohortResponse(
    UUID id,
    @JsonProperty("course_code") String courseCode,
    @JsonProperty("course_name") String courseName,
    @JsonProperty("cohort_name") String cohortName,
    @JsonProperty("cohort_status") String cohortStatus,
    String role) {

  /**
   * @param summary resumen de dominio
   * @return respuesta HTTP equivalente
   */
  public static CohortResponse fromDomain(CohortSummary summary) {
    return new CohortResponse(
        summary.cohortId(),
        summary.courseCode(),
        summary.courseName(),
        summary.cohortName(),
        summary.cohortStatus(),
        summary.role().name());
  }
}
