package ar.edu.utn.frc.tup.piv.llm.application.worker;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedPage;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.HtmlDocumentExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.IngestionQualityBelowThresholdException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MarkdownExtractionPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagJobState;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SectionContent;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SourceType;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class SectionMaterialExtractorTest {

  private final HtmlDocumentExtractionPort html = mock(HtmlDocumentExtractionPort.class);
  private final MarkdownExtractionPort markdown = mock(MarkdownExtractionPort.class);
  private final SectionMaterialExtractor extractor = new SectionMaterialExtractor(html, markdown);

  private RagIngestionJob jobWithSection(String text, String format) {
    return new RagIngestionJob(
        new RagIngestionJob.Identity(UUID.randomUUID(), UUID.randomUUID()),
        new RagIngestionJob.Source(
            "sec-1", SourceType.SECTION, null, null, 1,
            new RagIngestionJob.Correlation("trace-1", "req-1")),
        new RagIngestionJob.Progress(
            RagJobState.QUEUED, 0, null, null, OffsetDateTime.now(), OffsetDateTime.now()),
        SectionContent.of(text, format));
  }

  @Test
  void blankOrNullContentFailsQualityCheck() {
    RagIngestionJob nullJob = jobWithSection(null, "HTML");
    assertThatThrownBy(() -> extractor.extract(nullJob))
        .isInstanceOf(IngestionQualityBelowThresholdException.class);

    RagIngestionJob blankJob = jobWithSection("   ", "MARKDOWN");
    assertThatThrownBy(() -> extractor.extract(blankJob))
        .isInstanceOf(IngestionQualityBelowThresholdException.class);
  }

  @Test
  void extractsHtmlSuccessfully() {
    when(html.extract(any())).thenReturn(List.of(new ExtractedPage(1, "Texto HTML")));

    RagIngestionJob job = jobWithSection("<h2>Titulo</h2>", "HTML");
    List<ExtractedPage> pages = extractor.extract(job);

    assertThat(pages).hasSize(1);
    assertThat(pages.getFirst().text()).isEqualTo("Texto HTML");
  }

  @Test
  void extractsMarkdownSuccessfully() {
    when(markdown.extract(any(), any(), any())).thenReturn(List.of(new ExtractedPage(1, "Texto Markdown")));

    RagIngestionJob job = jobWithSection("# Titulo", "MARKDOWN");
    List<ExtractedPage> pages = extractor.extract(job);

    assertThat(pages).hasSize(1);
    assertThat(pages.getFirst().text()).isEqualTo("Texto Markdown");
  }

  @Test
  void emptyExtractedPagesFailsQualityCheck() {
    when(html.extract(any())).thenReturn(List.of());

    RagIngestionJob job = jobWithSection("<p></p>", "HTML");
    assertThatThrownBy(() -> extractor.extract(job))
        .isInstanceOf(IngestionQualityBelowThresholdException.class);
  }

  @Test
  void missingPortsThrowIllegalStateException() {
    SectionMaterialExtractor withoutExtractors = new SectionMaterialExtractor(null, null);

    RagIngestionJob htmlJob = jobWithSection("<p>Test</p>", "HTML");
    assertThatThrownBy(() -> withoutExtractors.extract(htmlJob))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("HtmlDocumentExtractionPort no configurado");

    RagIngestionJob mdJob = jobWithSection("Test", "MARKDOWN");
    assertThatThrownBy(() -> withoutExtractors.extract(mdJob))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("MarkdownExtractionPort no configurado");
  }
}
