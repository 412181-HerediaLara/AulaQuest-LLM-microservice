package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpPdfExtractionException;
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

  /** Texto de la primera página (la portada), para validar el título.
   * @param pdfBytes bytes
   * @return texto de la portada; vacío si el PDF no tiene páginas
   * @throws HelpPdfValidationException si el PDF no se puede leer
   */
  public String coverText(byte[] pdfBytes) {
    try (PDDocument document = Loader.loadPDF(
        new RandomAccessReadBuffer(pdfBytes), "", null, null, IOUtils.createTempFileOnlyStreamCache())) {
      if (document.getNumberOfPages() == 0) {
        return "";
      }
      PDFTextStripper stripper = new PDFTextStripper();
      stripper.setStartPage(1);
      stripper.setEndPage(1);
      return stripper.getText(document);
    } catch (IOException | RuntimeException e) {
      // PDFBox también falla con excepciones no chequeadas ante PDFs corruptos.
      HelpPdfValidationException unreadable =
          new HelpPdfValidationException("No se pudo leer el PDF para validar la portada");
      unreadable.initCause(e);
      throw unreadable;
    }
  }

  /** Extrae texto de páginas PDF.
   * @param pdfBytes bytes
   * @return páginas
   */
  public List<HelpExtractedPage> extractPages(byte[] pdfBytes) {
    requirePdfSignature(pdfBytes);

    // Streams decodificados a archivos temporales, no al heap.
    try (PDDocument document = Loader.loadPDF(
        new RandomAccessReadBuffer(pdfBytes), "", null, null, IOUtils.createTempFileOnlyStreamCache())) {
      int totalPages = document.getNumberOfPages();
      if (totalPages == 0) {
        throw new HelpPdfExtractionException("El documento PDF no contiene páginas");
      }

      if (totalPages > MAX_PAGES) {
        throw new HelpPdfValidationException(
            "El PDF supera el máximo de " + MAX_PAGES + " páginas (tiene " + totalPages + ")");
      }

      PDFTextStripper stripper = new PDFTextStripper();
      List<HelpExtractedPage> pages = new ArrayList<>(totalPages);
      boolean hasText = false;

      for (int pageNum = 1; pageNum <= totalPages; pageNum++) {
        stripper.setStartPage(pageNum);
        stripper.setEndPage(pageNum);
        String cleaned = stripper.getText(document).trim();
        pages.add(new HelpExtractedPage(pageNum, cleaned));
        hasText |= !cleaned.isEmpty();
      }

      if (!hasText) {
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
