package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedPage;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.InvalidDocumentSourceException;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.apache.tika.exception.EncryptedDocumentException;
import org.apache.tika.exception.TikaException;
import org.apache.tika.metadata.Metadata;
import org.apache.tika.parser.AutoDetectParser;
import org.apache.tika.parser.ParseContext;
import org.springframework.stereotype.Component;
import org.xml.sax.Attributes;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

/** Adaptador de {@link DocumentExtractionPort} usando Apache Tika SAX. */
@Component
public class TikaDocumentExtractionAdapter implements DocumentExtractionPort {

  @Override
  public ExtractedDocument extractTextWithPages(byte[] documentBytes) throws IOException {
    if (documentBytes == null || documentBytes.length == 0) {
      throw new InvalidDocumentSourceException("El archivo esta vacio: no tiene contenido para indexar.");
    }

    org.apache.tika.Tika tika = new org.apache.tika.Tika();
    String mediaType = tika.detect(documentBytes);
    if (!"application/pdf".equals(mediaType)
        && !"application/vnd.openxmlformats-officedocument.wordprocessingml.document".equals(mediaType)
        && !"application/vnd.openxmlformats-officedocument.presentationml.presentation".equals(mediaType)) {
      throw new InvalidDocumentSourceException("El archivo detectado es " + mediaType + " y no esta en la lista blanca (PDF, DOCX, PPTX).");
    }

    AutoDetectParser parser = new AutoDetectParser();
    Metadata metadata = new Metadata();
    ParseContext context = new ParseContext();

    PageTrackingHandler handler = new PageTrackingHandler();
    org.apache.tika.sax.WriteOutContentHandler secureHandler =
        new org.apache.tika.sax.WriteOutContentHandler(handler, 26214400);

    try (ByteArrayInputStream stream = new ByteArrayInputStream(documentBytes)) {
      parser.parse(stream, secureHandler, metadata, context);
    } catch (EncryptedDocumentException e) {
      throw new InvalidDocumentSourceException(
          "El archivo esta protegido con contrasena. Subi una copia sin cifrar para poder indexarlo.", e);
    } catch (TikaException | SAXException e) {
      throw new InvalidDocumentSourceException(
          "El archivo no se pudo abrir como documento: esta danado o su formato es desconocido.", e);
    }

    List<ExtractedPage> extractedPages = new ArrayList<>();
    StringBuilder fullTextBuilder = new StringBuilder();

    List<String> rawPages = handler.getPages();
    for (int i = 0; i < rawPages.size(); i++) {
      String cleanedText = cleanText(rawPages.get(i));
      if (!cleanedText.isBlank()) {
        int pageNumber = i + 1;
        extractedPages.add(new ExtractedPage(pageNumber, cleanedText));
        fullTextBuilder.append(cleanedText).append("\n\n");
      }
    }

    return new ExtractedDocument(rawPages.size(), extractedPages, fullTextBuilder.toString().trim());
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

  private static class PageTrackingHandler extends DefaultHandler {
    private final List<String> pages = new ArrayList<>();
    private StringBuilder currentPage = new StringBuilder();
    private boolean started = false;

    @Override
    public void startElement(String uri, String localName, String qName, Attributes attributes) {
      if ("div".equalsIgnoreCase(localName) || "div".equalsIgnoreCase(qName)) {
        String clazz = attributes.getValue("class");
        if ("page".equals(clazz) || "slide-content".equals(clazz)) {
          if (started) {
            pages.add(currentPage.toString());
            currentPage = new StringBuilder();
          }
          started = true;
        }
      } else if ("p".equalsIgnoreCase(localName) || "p".equalsIgnoreCase(qName)) {
        currentPage.append("\n");
      }
    }

    @Override
    public void characters(char[] ch, int start, int length) {
      currentPage.append(ch, start, length);
    }

    @Override
    public void endDocument() {
      if (started || !currentPage.isEmpty()) {
        pages.add(currentPage.toString());
      }
    }

    public List<String> getPages() {
      if (pages.isEmpty() && !currentPage.isEmpty()) {
        return List.of(currentPage.toString());
      }
      return pages;
    }
  }
}
