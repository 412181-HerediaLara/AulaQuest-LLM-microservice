package ar.edu.utn.frc.tup.piv.llm.application.service.help;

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

  /**
   * @param pdfExtractorParam extractor de páginas PDF
   * @param manualParserParam lector de la estructura del manual
   */
  public HelpManualReader(HelpPdfExtractor pdfExtractorParam, HelpManualParser manualParserParam) {
    this.pdfExtractor = pdfExtractorParam;
    this.manualParser = manualParserParam;
  }

  /**
   * @param pdfBytes bytes del PDF
   * @return páginas con su texto
   */
  public List<HelpExtractedPage> pages(byte... pdfBytes) {
    return pdfExtractor.extractPages(pdfBytes);
  }

  /**
   * @param pages páginas extraídas
   * @return funcionalidades con sus apartados; vacío si no sigue la estructura
   */
  public List<HelpParsedFeature> features(List<HelpExtractedPage> pages) {
    return manualParser.parse(pages);
  }
}
