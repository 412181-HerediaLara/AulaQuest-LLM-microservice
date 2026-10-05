package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.util.List;
import java.util.UUID;

/** Evalúa la calidad de una ingesta antes de darla por buena (HU #3989,
 * tarea 3995). Puro y determinístico, sin Spring. */
public final class IngestionQualityEvaluator {

  /** Umbrales aplicados por esta instancia. */
  private final QualityThresholds thresholds;

  /** @param thresholdsParam umbrales de calidad */
  public IngestionQualityEvaluator(QualityThresholds thresholdsParam) {
    this.thresholds = thresholdsParam;
  }

  /** @param documentId documento indexado
   * @param courseCohortId cohorte propietaria
   * @param contentId identidad del material en Tema 02
   * @param version versión del material
   * @param pages páginas extraídas, en orden
   * @return el reporte de calidad evaluado */
  public QualityReport evaluate(
      UUID documentId,
      UUID courseCohortId,
      String contentId,
      int version,
      List<ExtractedPage> pages) {
    int pageCount = pages == null ? 0 : pages.size();
    long totalChars = 0;
    long nonPrintable = 0;
    int pagesWithoutText = 0;
    if (pages != null) {
      for (ExtractedPage page : pages) {
        String text = page.text() == null ? "" : page.text();
        totalChars += text.length();
        nonPrintable += countNonPrintable(text);
        if (text.isBlank()) {
          pagesWithoutText++;
        }
      }
    }
    double charsPerPage = pageCount == 0 ? 0.0 : (double) totalChars / pageCount;
    double nonPrintableRatio = totalChars == 0 ? 0.0 : (double) nonPrintable / totalChars;
    double withoutRatio = pageCount == 0 ? 1.0 : (double) pagesWithoutText / pageCount;
    boolean passed =
        pageCount > 0
            && charsPerPage >= thresholds.minCharsPerPage()
            && nonPrintableRatio <= thresholds.maxNonPrintableRatio()
            && withoutRatio <= thresholds.maxPagesWithoutChunksRatio();
    return new QualityReport(
        documentId,
        courseCohortId,
        contentId,
        version,
        pageCount,
        charsPerPage,
        nonPrintableRatio,
        pagesWithoutText,
        thresholds.minCharsPerPage(),
        passed);
  }

  private static long countNonPrintable(String text) {
    return text.chars()
        .filter(
            character ->
                Character.isISOControl(character)
                    && character != '\n'
                    && character != '\r'
                    && character != '\t')
        .count();
  }
}
