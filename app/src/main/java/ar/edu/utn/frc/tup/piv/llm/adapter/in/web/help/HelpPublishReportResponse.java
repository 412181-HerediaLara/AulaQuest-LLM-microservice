package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.help;

import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpPublishReport;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record HelpPublishReportResponse(@JsonProperty("published_features") int publishedFeatures,
    @JsonProperty("skipped_features") int skippedFeatures, @JsonProperty("image_count") int imageCount,
    @JsonProperty("warning_count") int warningCount, List<Entry> entries) {
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public record Entry(String severity, String code, @JsonProperty("feature_number") String featureNumber,
      @JsonProperty("feature_title") String featureTitle, String message, Integer line) { }
  /**
   * Maps a domain value.
   * @param report domain value
   * @return response or null
   */
  public static HelpPublishReportResponse fromDomain(HelpPublishReport report) {
    return report == null ? null : new HelpPublishReportResponse(report.publishedFeatures(), report.skippedFeatures(),
        report.imageCount(), report.warningCount(), report.entries().stream().map(entry -> new Entry(
            entry.severity(), entry.code(), entry.featureNumber(), entry.featureTitle(), entry.message(),
            entry.line())).toList());
  }
}
