package ar.edu.utn.frc.tup.piv.llm.domain.help;

import java.util.List;

public record HelpPublishReport(int publishedFeatures, int skippedFeatures, int imageCount,
    int warningCount, List<Entry> entries) {
  public record Entry(String severity, String code, String featureNumber, String featureTitle,
      String message, Integer line) { }
}
