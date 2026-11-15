package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.help;

import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpPublishReport;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

// Reporte de publicación de un manual Markdown, en la respuesta HTTP:
// publicadas, omitidas, imágenes guardadas, avisos y el detalle.
@JsonInclude(JsonInclude.Include.NON_NULL)
public record HelpPublishReportResponse(@JsonProperty("published_features") int publishedFeatures,
    @JsonProperty("skipped_features") int skippedFeatures, @JsonProperty("image_count") int imageCount,
    @JsonProperty("warning_count") int warningCount, List<Entry> entries) {
  // Una omisión o un aviso: severidad (SKIPPED o WARNING), código, mensaje
  // y, si se conocen, número y título de la funcionalidad y línea.
  @JsonInclude(JsonInclude.Include.NON_NULL)
  public record Entry(String severity, String code, @JsonProperty("feature_number") String featureNumber,
      @JsonProperty("feature_title") String featureTitle, String message, Integer line) { }

  /**
   * Mapea el reporte del dominio.
   * @param report reporte del dominio, o null
   * @return respuesta, o null si no hay reporte
   */
  public static HelpPublishReportResponse fromDomain(HelpPublishReport report) {
    return report == null ? null : new HelpPublishReportResponse(report.publishedFeatures(), report.skippedFeatures(),
        report.imageCount(), report.warningCount(), report.entries().stream().map(entry -> new Entry(
            entry.severity(), entry.code(), entry.featureNumber(), entry.featureTitle(), entry.message(),
            entry.line())).toList());
  }
}
