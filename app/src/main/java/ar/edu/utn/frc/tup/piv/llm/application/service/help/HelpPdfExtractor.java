package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpPdfValidationException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.io.IOUtils;
import org.apache.pdfbox.io.RandomAccessReadBuffer;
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

  /** Tope de páginas: acota el costo del único hilo de indexación. */
  static final int MAX_PAGES = 1000;

  /** Constructor sin estado. */
  HelpPdfExtractor() {
    // Sin colaboradores: la extracción solo usa PDFBox.
  }

  /** Comprueba que los bytes sean un PDF (lectura de los primeros bytes).
   * @param pdfBytes bytes del archivo
   * @throws HelpPdfValidationException si está vacío o no tiene la firma %PDF
   */
  public static void requirePdfSignature(byte[] pdfBytes) {
    if (pdfBytes == null || pdfBytes.length < PDF_HEADER_MIN_LENGTH) {
      throw new HelpPdfValidationException("El archivo PDF está vacío o corrupto");
    }
    String header = new String(
        pdfBytes, 0, Math.min(pdfBytes.length, HEADER_PROBE_LENGTH), StandardCharsets.ISO_8859_1);
    if (!header.contains(PDF_MAGIC)) {
      throw new HelpPdfValidationException("El archivo provisto no tiene formato PDF válido (falta firma %PDF)");
    }
  }

  /** Extrae texto de páginas PDF. Corre en el pedido: todo error es un 400.
   * @param pdfBytes bytes
   * @return páginas
   * @throws HelpPdfValidationException si es ilegible, sin texto o muy largo
   */
  public List<HelpExtractedPage> extractPages(byte[] pdfBytes) {
    requirePdfSignature(pdfBytes);
    Extraction extraction = read(pdfBytes);
    if (extraction.totalPages() == 0) {
      throw new HelpPdfValidationException("El documento PDF no contiene páginas");
    }
    if (extraction.totalPages() > MAX_PAGES) {
      throw new HelpPdfValidationException(
          "El PDF supera el máximo de " + MAX_PAGES + " páginas (tiene " + extraction.totalPages() + ")");
    }
    if (extraction.pages().stream().allMatch(page -> page.text().isEmpty())) {
      throw new HelpPdfValidationException("El PDF no contiene texto extraíble");
    }
    return extraction.pages();
  }

  // Solo PDFBox dentro del try: sus fallos, chequeados o no, son un PDF ilegible.
  private static Extraction read(byte[] pdfBytes) {
    // Streams decodificados a archivos temporales, no al heap.
    try (PDDocument document = Loader.loadPDF(
        new RandomAccessReadBuffer(pdfBytes), "", null, null, IOUtils.createTempFileOnlyStreamCache())) {
      int totalPages = document.getNumberOfPages();
      List<HelpExtractedPage> pages = new ArrayList<>();
      // Sobre el tope no se extrae nada: el PDF se rechaza igual.
      if (totalPages <= MAX_PAGES) {
        PDFTextStripper stripper = new PDFTextStripper();
        for (int pageNum = 1; pageNum <= totalPages; pageNum++) {
          stripper.setStartPage(pageNum);
          stripper.setEndPage(pageNum);
          pages.add(new HelpExtractedPage(pageNum, stripper.getText(document).trim()));
        }
      }
      return new Extraction(totalPages, pages);
    } catch (IOException | RuntimeException e) {
      // PDFBox también falla con excepciones no chequeadas ante PDFs corruptos.
      HelpPdfValidationException unreadable = new HelpPdfValidationException("No se pudo procesar el archivo PDF");
      unreadable.initCause(e);
      throw unreadable;
    }
  }

  /**
   * Resultado de abrir el PDF.
   *
   * @param totalPages páginas del documento
   * @param pages texto de cada página; vacío si supera el tope
   */
  private record Extraction(int totalPages, List<HelpExtractedPage> pages) { }
}
