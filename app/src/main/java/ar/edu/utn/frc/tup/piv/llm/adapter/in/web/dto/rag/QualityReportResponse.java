package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rag;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.QualityReport;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import java.util.UUID;

// Reporte de calidad de una ingesta por versión (HU #3989/4008), en snake_case.
public record QualityReportResponse(
    @JsonProperty("document_id") UUID documentId,
    @JsonProperty("course_cohort_id") UUID courseCohortId,
    @JsonProperty("content_id") String contentId,
    @JsonProperty("version") int version,
    @JsonProperty("pages") int pages,
    @JsonProperty("chars_per_page_avg") double charsPerPageAvg,
    @JsonProperty("non_printable_ratio") double nonPrintableRatio,
    @JsonProperty("pages_without_text") int pagesWithoutText,
    @JsonProperty("threshold_value") int thresholdValue,
    @JsonProperty("passed") boolean passed,
    @JsonProperty("evaluated_at") OffsetDateTime evaluatedAt) {

  /** @param report reporte de calidad de dominio.
   * @return el DTO de frontera equivalente. */
  public static QualityReportResponse from(QualityReport report) {
    return new QualityReportResponse(
        report.documentId(),
        report.courseCohortId(),
        report.contentId(),
        report.version(),
        report.pages(),
        report.charsPerPageAvg(),
        report.nonPrintableRatio(),
        report.pagesWithoutText(),
        report.thresholdValue(),
        report.passed(),
        report.evaluatedAt());
  }
}
