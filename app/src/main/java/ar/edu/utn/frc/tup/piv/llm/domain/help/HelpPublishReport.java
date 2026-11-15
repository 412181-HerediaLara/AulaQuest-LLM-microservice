package ar.edu.utn.frc.tup.piv.llm.domain.help;

import java.util.List;

// Reporte de publicación de un manual Markdown: publicadas, omitidas,
// imágenes guardadas sin repetir, avisos (aunque el detalle esté recortado)
// y el detalle de omisiones y avisos.
public record HelpPublishReport(int publishedFeatures, int skippedFeatures, int imageCount,
    int warningCount, List<Entry> entries) {
  // Una omisión o un aviso: severidad (SKIPPED o WARNING), código, número y
  // título de la funcionalidad, mensaje y línea (null si no se conocen).
  public record Entry(String severity, String code, String featureNumber, String featureTitle,
      String message, Integer line) { }
}
