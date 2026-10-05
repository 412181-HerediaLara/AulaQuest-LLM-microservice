package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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

  /** Reconstruye el texto efectivamente indexado por página. Conserva el texto
   * extraído cuando existe y, si una página quedó sin texto pero aportó algún
   * fragmento (OCR, tabla o diagrama), usa el de esos fragmentos. Así una
   * escaneada rescatada por OCR no cuenta como "página sin texto", y una página
   * con tabla o diagrama —pero sin capa de texto— tampoco.
   * @param pages páginas extraídas, en orden
   * @param chunks fragmentos reales de la ingesta
   * @return las páginas con su texto efectivo, sin alterar señales ni orden */
  public static List<ExtractedPage> withIndexedText(
      List<ExtractedPage> pages, List<DocumentChunk> chunks) {
    if (pages == null) {
      return List.of();
    }
    Map<Integer, StringBuilder> textByPage = new HashMap<>();
    if (chunks != null) {
      for (DocumentChunk chunk : chunks) {
        String text = chunk.contentText();
        if (text == null || text.isBlank()) {
          continue;
        }
        textByPage
            .computeIfAbsent(chunk.pageNumber(), key -> new StringBuilder())
            .append(text)
            .append('\n');
      }
    }
    List<ExtractedPage> effective = new ArrayList<>(pages.size());
    for (ExtractedPage page : pages) {
      String original = page.text();
      if (original != null && !original.isBlank()) {
        effective.add(page);
        continue;
      }
      StringBuilder indexed = textByPage.get(page.pageNumber());
      effective.add(
          new ExtractedPage(
              page.pageNumber(), indexed == null ? "" : indexed.toString(), page.signals()));
    }
    return effective;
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
