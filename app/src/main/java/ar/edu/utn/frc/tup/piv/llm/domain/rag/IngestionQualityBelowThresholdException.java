package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.util.List;

/** El material no supera los umbrales de calidad de la ingesta (HU #3989,
 * tarea 3995). Se traduce a un 409 en la capa web. */
public class IngestionQualityBelowThresholdException extends RuntimeException {

  /** Versión de serialización. */
  private static final long serialVersionUID = 1L;

  /** Reporte que motivó el rechazo. */
  private final transient QualityReport qualityReport;

  /** Códigos de las reglas que no se cumplieron. */
  private final List<String> violatedRules;

  /** @param reportParam reporte de calidad que no superó los umbrales
   * @param failedRulesParam códigos de las reglas incumplidas */
  public IngestionQualityBelowThresholdException(
      QualityReport reportParam, List<String> failedRulesParam) {
    super(
        "El material no supera los umbrales de calidad [reglas="
            + String.join(",", failedRulesParam)
            + ", pages="
            + reportParam.pages()
            + ", charsPerPageAvg="
            + reportParam.charsPerPageAvg()
            + ", threshold="
            + reportParam.thresholdValue()
            + "]");
    this.qualityReport = reportParam;
    this.violatedRules = List.copyOf(failedRulesParam);
  }

  /** @return el reporte de calidad asociado */
  public QualityReport report() {
    return qualityReport;
  }

  /** @return los códigos de las reglas incumplidas */
  public List<String> failedRules() {
    return violatedRules;
  }
}
