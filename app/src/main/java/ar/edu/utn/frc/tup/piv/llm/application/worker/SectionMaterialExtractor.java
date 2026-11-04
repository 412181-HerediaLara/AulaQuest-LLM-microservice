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

  /** Parser HTML. */
  private final HtmlDocumentExtractionPort htmlExtractor;

  /** Parser Markdown. */
  private final MarkdownExtractionPort markdownExtractor;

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
    String content = job.inlineContent();
    String format = job.inlineFormat();
    if (content == null || content.isBlank()) {
      throw qualityFailure(job);
    }
    List<ExtractedPage> pages;
    if (SectionContent.Format.HTML.name().equalsIgnoreCase(format)) {
      if (htmlExtractor == null) {
        throw new IllegalStateException("HtmlDocumentExtractionPort no configurado");
      }
      pages = htmlExtractor.extract(content.getBytes(StandardCharsets.UTF_8));
    } else {
      if (markdownExtractor == null) {
        throw new IllegalStateException("MarkdownExtractionPort no configurado");
      }
      pages = markdownExtractor.extract(content, null, null);
    }
    if (pages == null || pages.isEmpty()) {
      throw qualityFailure(job);
    }
    return pages;
  }

  private IngestionQualityBelowThresholdException qualityFailure(RagIngestionJob job) {
    return new IngestionQualityBelowThresholdException(
        new QualityReport(
            null, job.courseCohortId(), job.contentId(), job.version(), 0, 0.0, 0.0,
            0, 0, false, null),
        List.of(QUALITY_CHECK_FAILED));
  }
}
