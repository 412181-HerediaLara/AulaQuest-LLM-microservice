package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Lee un manual PDF: extrae el texto de las páginas y reconoce su estructura.
 */
@Component
public class HelpManualReader {

  /** Extractor de páginas del PDF. */
  private final HelpPdfExtractor pdfExtractor;

  /** Lector de la estructura del manual. */
  private final HelpManualParser manualParser;

  /** Límites de la carga. */
  private final HelpManualLimits limits;

  /**
   * @param pdfExtractorParam extractor de páginas PDF
   * @param manualParserParam lector de la estructura del manual
   * @param limitsParam límites de la carga
   */
  public HelpManualReader(
      HelpPdfExtractor pdfExtractorParam, HelpManualParser manualParserParam, HelpManualLimits limitsParam) {
    this.pdfExtractor = pdfExtractorParam;
    this.manualParser = manualParserParam;
    this.limits = limitsParam;
  }

  /** @return tamaño máximo del PDF, en bytes */
  public long maxFileSizeBytes() {
    return limits.maxFileSizeBytes();
  }

  /**
   * Lee un PDF con las mismas reglas que un ZIP Markdown, en el pedido.
   *
   * @param pdfBytes bytes del PDF
   * @param audience audiencia elegida al subir
   * @return funcionalidades publicables, reporte y cantidad de páginas
   */
  public Read read(byte[] pdfBytes, HelpAudience audience) {
    List<HelpExtractedPage> pages = pdfExtractor.extractPages(pdfBytes);
    // Texto crudo: un título repetido como encabezado de página no se pierde.
    List<String> lines = pages.stream().flatMap(page -> page.text().lines()).toList();
    HelpManualRules.requireAudience(HelpManualRules.coverOf(lines), audience);
    HelpParsedManual parsed = manualParser.parse(pages);
    HelpManualRules.requirePublishable(parsed);
    return new Read(parsed, pages.size());
  }

  /**
   * PDF leído.
   *
   * @param parsed funcionalidades publicables y reporte
   * @param pageCount páginas del PDF
   */
  public record Read(HelpParsedManual parsed, int pageCount) { }
}
