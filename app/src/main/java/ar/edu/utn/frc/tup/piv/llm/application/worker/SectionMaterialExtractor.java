package ar.edu.utn.frc.tup.piv.llm.application.worker;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedPage;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.HtmlDocumentExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.IngestionQualityBelowThresholdException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MarkdownExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.QualityReport;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SectionContent;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Extrae el contenido de una sección editorial (HTML o Markdown)
 * en memoria (SDD 10).
 */
final class SectionMaterialExtractor {

  /** Código de fallo cuando la sección no aporta contenido indexable. */
  private static final String QUALITY_CHECK_FAILED = "QUALITY_CHECK_FAILED";

  /** Marca de orden de bytes UTF-8. */
  private static final byte[] UTF8_BOM = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};

  /** Parser HTML. */
  private final HtmlDocumentExtractionPort htmlExtractor;

  /** Parser Markdown. */
  private final MarkdownExtractionPort markdownExtractor;

  /**
   * @param extractors extractores configurados del worker
   * @return el extractor de secciones con los parsers de documentos disponibles
   */
  static SectionMaterialExtractor from(RagIngestionJobWorker.Extractors extractors) {
    RagIngestionJobWorker.Extractors.Documents documents = extractors.documents();
    return documents == null
        ? new SectionMaterialExtractor(null, null)
        : new SectionMaterialExtractor(documents.html(), documents.markdown());
  }

  /**
   * @param htmlParam parser HTML
   * @param markdownParam parser Markdown
   */
  SectionMaterialExtractor(
      HtmlDocumentExtractionPort htmlParam, MarkdownExtractionPort markdownParam) {
    this.htmlExtractor = htmlParam;
    this.markdownExtractor = markdownParam;
  }

  /**
   * Extrae las páginas de una sección en memoria.
   *
   * @param job trabajo de sección con contenido inline
   * @return lista de páginas extraídas
   */
  List<ExtractedPage> extract(RagIngestionJob job) {
    if (!job.hasSectionContent()) {
      throw qualityFailure(job);
    }
    SectionContent section = job.section();
    List<ExtractedPage> pages = switch (section.format()) {
      case HTML -> extractHtml(section.text());
      case MARKDOWN -> extractMarkdown(section.text());
    };
    if (pages == null || pages.isEmpty()) {
      throw qualityFailure(job);
    }
    return pages;
  }

  private List<ExtractedPage> extractHtml(String html) {
    if (htmlExtractor == null) {
      throw new IllegalStateException("HtmlDocumentExtractionPort no configurado");
    }
    // El texto ya está decodificado: el BOM UTF-8 evita que Jsoup lo
    // reinterprete con un <meta charset> distinto declarado en el HTML.
    byte[] body = html.getBytes(StandardCharsets.UTF_8);
    byte[] withBom = new byte[body.length + UTF8_BOM.length];
    System.arraycopy(UTF8_BOM, 0, withBom, 0, UTF8_BOM.length);
    System.arraycopy(body, 0, withBom, UTF8_BOM.length, body.length);
    return htmlExtractor.extract(withBom);
  }

  private List<ExtractedPage> extractMarkdown(String markdown) {
    if (markdownExtractor == null) {
      throw new IllegalStateException("MarkdownExtractionPort no configurado");
    }
    return markdownExtractor.extract(markdown, null, null);
  }

  private IngestionQualityBelowThresholdException qualityFailure(RagIngestionJob job) {
    return new IngestionQualityBelowThresholdException(
        new QualityReport(
            null, job.courseCohortId(), job.contentId(), job.version(), 0, 0.0, 0.0,
            0, 0, false, null),
        List.of(QUALITY_CHECK_FAILED));
  }
}
