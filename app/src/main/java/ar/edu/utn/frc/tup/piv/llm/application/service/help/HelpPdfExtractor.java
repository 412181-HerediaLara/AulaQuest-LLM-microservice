package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpPdfExtractionException;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpPdfValidationException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.stereotype.Component;

/** Extractor de PDF. */
@Component
public class HelpPdfExtractor {

  /** Firma PDF. */
  private static final String PDF_MAGIC = "%PDF";

  /** Longitud de cabecera. */
  private static final int HEADER_PROBE_LENGTH = 1024;

  /** Longitud mínima. */
  private static final int PDF_HEADER_MIN_LENGTH = 4;

  /** Constructor. */
  public HelpPdfExtractor() {
    init();
  }

  private void init() {
    // No-op constructor for PMD compliance
  }

  /** Extrae texto de páginas PDF.
   * @param pdfBytes bytes
   * @return páginas
   */
  public List<HelpExtractedPage> extractPages(byte[] pdfBytes) {
    if (pdfBytes == null || pdfBytes.length < PDF_HEADER_MIN_LENGTH) {
      throw new HelpPdfValidationException("El archivo PDF está vacío o corrupto");
    }
    String header = new String(
        pdfBytes, 0, Math.min(pdfBytes.length, HEADER_PROBE_LENGTH), StandardCharsets.ISO_8859_1);
    if (!header.contains(PDF_MAGIC)) {
      throw new HelpPdfValidationException("El archivo provisto no tiene formato PDF válido (falta firma %PDF)");
    }

    try (PDDocument document = Loader.loadPDF(pdfBytes)) {
      int totalPages = document.getNumberOfPages();
      if (totalPages == 0) {
        throw new HelpPdfExtractionException("El documento PDF no contiene páginas");
      }

      PDFTextStripper stripper = new PDFTextStripper();
      List<HelpExtractedPage> pages = new ArrayList<>(totalPages);
      StringBuilder allText = new StringBuilder();

      for (int pageNum = 1; pageNum <= totalPages; pageNum++) {
        stripper.setStartPage(pageNum);
        stripper.setEndPage(pageNum);
        String pageText = stripper.getText(document);
        String cleaned = pageText != null ? pageText.trim() : "";
        pages.add(new HelpExtractedPage(pageNum, cleaned));
        allText.append(cleaned);
      }

      if (allText.toString().isBlank()) {
        throw new HelpPdfExtractionException("El PDF no contiene texto extraíble");
      }

      return pages;
    } catch (IOException e) {
      HelpPdfValidationException ex = new HelpPdfValidationException("No se pudo procesar el archivo PDF");
      ex.initCause(e);
      throw ex;
    }
  }
}
