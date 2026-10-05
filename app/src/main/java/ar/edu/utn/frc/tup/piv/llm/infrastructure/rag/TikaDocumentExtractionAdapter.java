package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedPage;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.InvalidDocumentSourceException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.PageSignals;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.StringJoiner;
import org.apache.tika.exception.EncryptedDocumentException;
import org.apache.tika.exception.TikaException;
import org.apache.tika.metadata.Metadata;
import org.apache.tika.parser.AutoDetectParser;
import org.apache.tika.parser.ParseContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.xml.sax.Attributes;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

/** Adaptador de {@link DocumentExtractionPort} usando Apache Tika SAX. */
@Component
public class TikaDocumentExtractionAdapter implements DocumentExtractionPort {

  /** Diagnóstico de desajustes de paginado entre Tika y PDFBox. */
  private static final Logger LOG = LoggerFactory.getLogger(TikaDocumentExtractionAdapter.class);

  /** Tope de caracteres que el handler acumula antes de cortar la extracción.
   * 25 MiB: holgado para un curso, acotado para no retener un archivo hostil. */
  private static final int MAX_EXTRACTED_CHARS = 25 * 1024 * 1024;

  /** Tipos MIME documentales aceptados: PDF, ofimáticos OOXML/OLE2,
   * OpenDocument y RTF. */
  private static final java.util.Set<String> SUPPORTED_MEDIA_TYPES =
      java.util.Set.of(
          "application/pdf",
          "application/msword",
          "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
          "application/vnd.ms-excel",
          "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
          "application/vnd.ms-powerpoint",
          "application/vnd.openxmlformats-officedocument.presentationml.presentation",
          "application/vnd.oasis.opendocument.text",
          "application/vnd.oasis.opendocument.spreadsheet",
          "application/vnd.oasis.opendocument.presentation",
          "application/rtf",
          "text/rtf");

  /** Detector de tipo MIME reutilizable entre subidas. */
  private final org.apache.tika.Tika tika;

  /** Parser auto-detectante reutilizable: recrearlo por cada subida recargaba
   * todos los parsers. */
  private final AutoDetectParser parser;

  /** Calcula las señales por página de un PDF (HU #3989, tarea 3990). */
  private final PdfPageSignalExtractor signalExtractor =
      new PdfPageSignalExtractor(
          PdfPageSignalExtractor.DEFAULT_MIN_IMAGE_AREA, new PdfBoxTableExtractionAdapter());

  /** Crea el adaptador con el detector y el parser compartidos entre subidas. */
  public TikaDocumentExtractionAdapter() {
    this.tika = new org.apache.tika.Tika();
    this.parser = new AutoDetectParser();
  }

  /** Extrae el texto página por página, del PDF, DOCX o PPTX.
   * @param documentBytes contenido crudo del documento subido
   * @return texto extraído y paginado, sin las páginas en blanco
   * @throws IOException si la lectura del stream falla
   * @throws InvalidDocumentSourceException si el archivo está vacío, cifrado,
   *     dañado o su formato no está en la lista blanca */
  @Override
  public ExtractedDocument extractTextWithPages(byte[] documentBytes) throws IOException {
    if (documentBytes == null || documentBytes.length == 0) {
      throw new InvalidDocumentSourceException("El archivo esta vacio: no tiene contenido para indexar.");
    }

    String mediaType = tika.detect(documentBytes);
    if (!SUPPORTED_MEDIA_TYPES.contains(mediaType)) {
      throw new InvalidDocumentSourceException(
          "El archivo detectado es "
              + mediaType
              + " y no esta en la lista blanca de documentos soportados (PDF, Word, Excel,"
              + " PowerPoint, OpenDocument, RTF, texto).");
    }

    Metadata metadata = new Metadata();
    ParseContext context = new ParseContext();

    PageTrackingHandler handler = new PageTrackingHandler();
    org.apache.tika.sax.WriteOutContentHandler secureHandler =
        new org.apache.tika.sax.WriteOutContentHandler(handler, MAX_EXTRACTED_CHARS);

    try (ByteArrayInputStream stream = new ByteArrayInputStream(documentBytes)) {
      parser.parse(stream, secureHandler, metadata, context);
    } catch (EncryptedDocumentException e) {
      throw new InvalidDocumentSourceException(
          "El archivo esta protegido con contrasena. Subi una copia sin cifrar para poder indexarlo.", e);
    } catch (TikaException | SAXException e) {
      throw new InvalidDocumentSourceException(
          "El archivo no se pudo abrir como documento: esta danado o su formato es desconocido.", e);
    }

    List<String> rawPages = handler.getPages();
    List<PageSignals> signals = pageSignals(mediaType, documentBytes, rawPages.size());
    StringBuilder fullTextBuilder = new StringBuilder();
    List<ExtractedPage> extractedPages = buildExtractedPages(rawPages, signals, fullTextBuilder);
    int pageCount = Math.max(rawPages.size(), signals.size());
    return new ExtractedDocument(pageCount, extractedPages, fullTextBuilder.toString().trim());
  }

  /** Arma las páginas extraídas de Tika y PDFBox, conservando las escaneadas
   * sin texto para que el clasificador las enrute a OCR (#3989).
   * @param rawPages texto crudo por página de Tika
   * @param signals señales por página de PDFBox
   * @param fullText acumulador del texto completo del documento
   * @return las páginas no vacías, en orden */
  private List<ExtractedPage> buildExtractedPages(
      List<String> rawPages, List<PageSignals> signals, StringBuilder fullText) {
    List<ExtractedPage> extractedPages = new ArrayList<>();
    int pageCount = Math.max(rawPages.size(), signals.size());
    for (int i = 0; i < pageCount; i++) {
      String cleanedText = i < rawPages.size() ? cleanText(rawPages.get(i)) : "";
      PageSignals pageSignals = i < signals.size() ? signals.get(i) : PageSignals.NONE;
      if (!cleanedText.isBlank() || pageSignals.imageAreaRatio() > 0.0) {
        int pageNumber = i + 1;
        extractedPages.add(new ExtractedPage(pageNumber, cleanedText, pageSignals));
        if (!cleanedText.isBlank()) {
          fullText.append(cleanedText).append("\n\n");
        }
      }
    }
    return extractedPages;
  }

  /** @param mediaType tipo MIME detectado
   * @param documentBytes contenido crudo
   * @param tikaPageCount cantidad de páginas que reportó Tika
   * @return una señal por página de PDFBox; lista vacía si no es un PDF */
  private List<PageSignals> pageSignals(String mediaType, byte[] documentBytes, int tikaPageCount) {
    if (!"application/pdf".equals(mediaType)) {
      return List.of();
    }
    List<PageSignals> signals = signalExtractor.extract(documentBytes);
    if (signals.size() != tikaPageCount) {
      LOG.warn(
          "Desajuste de paginado: Tika reportó {} páginas y PDFBox {}; se conservan las señales de"
              + " PDFBox para no perder páginas escaneadas",
          tikaPageCount,
          signals.size());
    }
    return signals;
  }

  private String cleanText(String text) {
    if (text == null) {
      return "";
    }
    return text.replace("\r\n", "\n")
        .replace("\r", "\n")
        .replaceAll("[\\t\\x0B\\f]+", " ")
        .replaceAll(" +", " ")
        .replaceAll("\n{3,}", "\n\n")
        .trim();
  }

  /** Acumula el texto de cada página en `div.page` o `div.slide-content`. */
  private static final class PageTrackingHandler extends DefaultHandler {
    /** Texto acumulado por página, ya cerrado. */
    private final List<String> pages = new ArrayList<>();
    /** Texto de la página que se está acumulando. */
    private StringJoiner currentPage = new StringJoiner("");
    /** Si ya se detectó el inicio de la primera página. */
    private boolean started;

    @Override
    public void startElement(String uri, String localName, String qName, Attributes attributes) {
      if ("div".equalsIgnoreCase(localName) || "div".equalsIgnoreCase(qName)) {
        String clazz = attributes.getValue("class");
        if ("page".equals(clazz) || "slide-content".equals(clazz)) {
          if (started) {
            pages.add(currentPage.toString());
            currentPage = new StringJoiner("");
          }
          started = true;
        }
      } else if ("p".equalsIgnoreCase(localName) || "p".equalsIgnoreCase(qName)) {
        currentPage.add("\n");
      }
    }

    @Override
    public void characters(char[] ch, int start, int length) {
      currentPage.add(new String(ch, start, length));
    }

    @Override
    public void endDocument() {
      if (started || currentPage.length() > 0) {
        pages.add(currentPage.toString());
      }
    }

    public List<String> getPages() {
      if (pages.isEmpty() && currentPage.length() > 0) {
        return List.of(currentPage.toString());
      }
      return pages;
    }
  }
}
