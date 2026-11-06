package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentPasswordProtectedException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedPage;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.InvalidDocumentSourceException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialRejectionException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.PageSignals;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.StringJoiner;
import org.apache.tika.exception.EncryptedDocumentException;
import org.apache.tika.exception.TikaException;
import org.apache.tika.metadata.Metadata;
import org.apache.tika.parser.AutoDetectParser;
import org.apache.tika.parser.ParseContext;
import org.apache.tika.parser.microsoft.OfficeParserConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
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

  /** Tipo MIME de PDF, que Tika y PDFBox comparten. */
  private static final String PDF_MEDIA_TYPE = "application/pdf";

  /** Tipos MIME documentales aceptados: PDF, ofimáticos OOXML/OLE2,
   * OpenDocument y RTF. */
  private static final Set<String> SUPPORTED_MEDIA_TYPES =
      Set.of(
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
          "text/rtf",
          // Texto del contrato v1.3.0: un binario declarado como texto se
          // detecta
          // como application/octet-stream y queda afuera de esta lista.
          "text/csv",
          "text/plain");

  /** Tipos MIME correspondientes a presentaciones de diapositivas. */
  private static final Set<String> PRESENTATION_MEDIA_TYPES =
      Set.of(
          "application/vnd.ms-powerpoint",
          "application/vnd.openxmlformats-officedocument.presentationml.presentation",
          "application/vnd.oasis.opendocument.presentation");

  /** Mínimo de tokens útiles para que una presentación no sea descartada. */
  private static final int MIN_PRESENTATION_TOKENS = 50;

  /** Factor estimado de sub-tokens por palabra en lenguaje natural. */
  private static final double SUBTOKENS_PER_WORD = 1.3;

  /** Detector de tipo MIME reutilizable entre subidas. */
  private final org.apache.tika.Tika tika;

  /** Parser auto-detectante reutilizable: recrearlo por cada subida recargaba
   * todos los parsers. */
  private final AutoDetectParser parser;

  /** Tope de páginas de un documento: acota el trabajo aguas abajo (OCR,
   * embeddings y fragmentos en memoria) para que un PDF patológico no agote el
   * contenedor. */
  private final int maxPages;

  /** Calcula las señales por página de un PDF (HU #3989, tarea 3990). */
  private final PdfPageSignalExtractor signalExtractor =
      new PdfPageSignalExtractor(
          PdfPageSignalExtractor.DEFAULT_MIN_IMAGE_AREA, new PdfBoxTableExtractionAdapter());

  /** Crea el adaptador con el detector y el parser compartidos entre subidas.
   * @param maxPagesParam tope de páginas por documento */
  public TikaDocumentExtractionAdapter(
      @Value("${llm.rag.max-pages:2000}") int maxPagesParam) {
    this.tika = new org.apache.tika.Tika();
    this.parser = new AutoDetectParser();
    this.maxPages = maxPagesParam;
  }

  /** Detecta el tipo por contenido (no por extensión ni por lo declarado).
   * @param documentBytes contenido crudo del documento
   * @return el tipo MIME detectado, o {@code null} si no hay bytes */
  @Override
  public String detectMediaType(byte[] documentBytes) {
    return documentBytes == null || documentBytes.length == 0 ? null : tika.detect(documentBytes);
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
    OfficeParserConfig officeConfig = new OfficeParserConfig();
    officeConfig.setIncludeSlideNotes(false);
    officeConfig.setIncludeDeletedContent(false);
    context.set(OfficeParserConfig.class, officeConfig);

    // B3: para un PDF, el tope de páginas se aplica ANTES del parseo completo
    // de
    // Tika. PDFBox lee el paginado del xref sin extraer el texto, así que un
    // documento enorme se rechaza temprano y no retiene la memoria del parseo.
    if (PDF_MEDIA_TYPE.equals(mediaType)) {
      enforcePdfPageCap(documentBytes);
    }

    PageTrackingHandler handler = new PageTrackingHandler();
    org.apache.tika.sax.WriteOutContentHandler secureHandler =
        new org.apache.tika.sax.WriteOutContentHandler(handler, MAX_EXTRACTED_CHARS);

    try (ByteArrayInputStream stream = new ByteArrayInputStream(documentBytes)) {
      parser.parse(stream, secureHandler, metadata, context);
    } catch (EncryptedDocumentException e) {
      throw new DocumentPasswordProtectedException(
          "El archivo esta protegido con contrasena. Subi una copia sin cifrar para poder indexarlo.", e);
    } catch (TikaException | SAXException e) {
      throw new InvalidDocumentSourceException(
          "El archivo no se pudo abrir como documento: esta danado o su formato es desconocido.", e);
    }

    List<String> rawPages = handler.getPages();
    List<PageSignals> signals = pageSignals(mediaType, documentBytes, rawPages.size());
    // PDFBox es la fuente autoritativa del paginado de un PDF: si Tika
    // reportara
    // menos páginas, se itera hasta el máximo para no perder una escaneada sin
    // capa de texto. Verificado con Tika 3.2.2: el parser PDF emite un div.page
    // por cada página, incluidas las intermedias en blanco, así que el índice
    // del handler coincide con el número de página y las señales de PDFBox no
    // se
    // corren (A1 PR #81).
    int pageCount = Math.max(rawPages.size(), signals.size());
    enforcePageCap(pageCount);
    ExtractedDocument document = buildDocument(pageCount, rawPages, signals);
    if (PRESENTATION_MEDIA_TYPES.contains(mediaType)
        && estimateTokens(document.fullText()) < MIN_PRESENTATION_TOKENS) {
      throw new MaterialRejectionException(
          "PPT_SLIDES_LOW_TEXT",
          "La presentación contiene muy poco texto legible. Si incluye imágenes de código o diagramas, "
              + "la IA no puede leerlos sin transcripción textual.");
    }
    return document;
  }

  private static int estimateTokens(String text) {
    if (text == null || text.isBlank()) {
      return 0;
    }
    int words = text.trim().split("\\s+").length;
    return Math.max(words, (int) Math.round(words * SUBTOKENS_PER_WORD));
  }

  /** @param pageCount cantidad de páginas detectadas
   * @param rawPages texto por página extraído por Tika
   * @param signals señales por página extraídas por PDFBox
   * @return el documento paginado, sin las páginas totalmente en blanco */
  private static ExtractedDocument buildDocument(
      int pageCount, List<String> rawPages, List<PageSignals> signals) {
    List<ExtractedPage> extractedPages = new ArrayList<>();
    StringBuilder fullTextBuilder = new StringBuilder();
    for (int i = 0; i < pageCount; i++) {
      String cleanedText = i < rawPages.size() ? cleanText(rawPages.get(i)) : "";
      PageSignals pageSignals = i < signals.size() ? signals.get(i) : PageSignals.NONE;
      // Una página sin capa de texto pero con imágenes (escaneada) no se omite:
      // se conserva para que el clasificador la enrute a OCR (#3989).
      if (!cleanedText.isBlank() || pageSignals.imageAreaRatio() > 0.0) {
        extractedPages.add(new ExtractedPage(i + 1, cleanedText, pageSignals));
        if (!cleanedText.isBlank()) {
          fullTextBuilder.append(cleanedText).append("\n\n");
        }
      }
    }
    return new ExtractedDocument(pageCount, extractedPages, fullTextBuilder.toString().trim());
  }

  /** Cuenta las páginas del PDF con PDFBox y aplica el tope antes de que Tika
   * extraiga todo el texto (B3). Si PDFBox no puede abrirlo, deja que Tika
   * reporte el archivo dañado con su propio mensaje.
   * @param documentBytes contenido crudo del PDF
   * @throws InvalidDocumentSourceException si el documento supera el tope */
  private void enforcePdfPageCap(byte[] documentBytes) {
    try (org.apache.pdfbox.pdmodel.PDDocument document =
        org.apache.pdfbox.Loader.loadPDF(documentBytes)) {
      enforcePageCap(document.getNumberOfPages());
    } catch (IOException malformed) {
      // Formato ilegible: lo clasifica el parseo de Tika más abajo.
      LOG.debug("PDFBox no pudo contar las páginas del PDF: {}", malformed.getMessage());
    }
  }

  /** @param pageCount páginas detectadas del documento
   * @throws InvalidDocumentSourceException si el documento supera el tope */
  private void enforcePageCap(int pageCount) {
    if (pageCount > maxPages) {
      // Un documento enorme no se procesa aguas abajo (OCR, embeddings y
      // fragmentos en memoria). Es un rechazo permanente: la subida responde
      // 422
      // y el worker lo manda a DLQ sin quedar RUNNING.
      throw new InvalidDocumentSourceException(
          "El documento tiene "
              + pageCount
              + " páginas y supera el máximo permitido de "
              + maxPages
              + " páginas.");
    }
  }

  /** @param mediaType tipo MIME detectado
   * @param documentBytes contenido crudo
   * @param tikaPageCount cantidad de páginas que reportó Tika
   * @return una señal por página de PDFBox; lista vacía si no es un PDF */
  private List<PageSignals> pageSignals(String mediaType, byte[] documentBytes, int tikaPageCount) {
    if (!PDF_MEDIA_TYPE.equals(mediaType)) {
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

  private static String cleanText(String text) {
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
    /** Nombre de etiqueta HTML para divisiones. */
    private static final String TAG_DIV = "div";
    /** Nombre de etiqueta HTML para párrafos. */
    private static final String TAG_P = "p";

    /** Texto acumulado por página, ya cerrado. */
    private final List<String> pages = new ArrayList<>();
    /** Texto de la página que se está acumulando. */
    private StringJoiner currentPage = new StringJoiner("");
    /** Si ya se detectó el inicio de la primera página. */
    private boolean started;
    /** Profundidad de anidación en bloques ignorados (notas de orador). */
    private int ignoredNesting;

    @Override
    public void startElement(String uri, String localName, String qName, Attributes attributes) {
      if (TAG_DIV.equalsIgnoreCase(localName) || TAG_DIV.equalsIgnoreCase(qName)) {
        handleDiv(attributes);
      } else if (ignoredNesting == 0 && (TAG_P.equalsIgnoreCase(localName) || TAG_P.equalsIgnoreCase(qName))) {
        currentPage.add("\n");
      }
    }

    private void handleDiv(Attributes attributes) {
      String clazz = attributes != null ? attributes.getValue("class") : null;
      if ("slide-notes".equalsIgnoreCase(clazz) || "notes".equalsIgnoreCase(clazz)) {
        ignoredNesting++;
        return;
      }
      if (ignoredNesting > 0) {
        ignoredNesting++;
        return;
      }
      if ("page".equals(clazz) || "slide-content".equals(clazz)) {
        if (started) {
          pages.add(currentPage.toString());
          currentPage = new StringJoiner("");
        }
        started = true;
      }
    }

    @Override
    public void endElement(String uri, String localName, String qName) {
      if ((TAG_DIV.equalsIgnoreCase(localName) || TAG_DIV.equalsIgnoreCase(qName)) && ignoredNesting > 0) {
        ignoredNesting--;
      }
    }

    @Override
    public void characters(char[] ch, int start, int length) {
      if (ignoredNesting == 0) {
        currentPage.add(new String(ch, start, length));
      }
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
