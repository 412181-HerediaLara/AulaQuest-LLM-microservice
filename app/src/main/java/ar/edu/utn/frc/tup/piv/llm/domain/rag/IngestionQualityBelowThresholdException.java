package ar.edu.utn.frc.tup.piv.llm.domain.rag;

/** El material no supera los umbrales de calidad de la ingesta (HU #3989,
 * tarea 3995). Se traduce a un 409 en la capa web. */
public class IngestionQualityBelowThresholdException extends RuntimeException {

  /** Versión de serialización. */
  private static final long serialVersionUID = 1L;

  /** Reporte que motivó el rechazo. */
  private final transient QualityReport qualityReport;

  /** @param reportParam reporte de calidad que no superó los umbrales */
  public IngestionQualityBelowThresholdException(QualityReport reportParam) {
    super(
        "El material no supera los umbrales de calidad [pages="
            + reportParam.pages()
            + ", charsPerPageAvg="
            + reportParam.charsPerPageAvg()
            + ", threshold="
            + reportParam.thresholdValue()
            + "]");
    this.qualityReport = reportParam;
  }

  /** @return el reporte de calidad asociado */
  public QualityReport report() {
    return qualityReport;
  }
}
