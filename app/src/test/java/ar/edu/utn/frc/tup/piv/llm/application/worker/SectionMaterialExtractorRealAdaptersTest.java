package ar.edu.utn.frc.tup.piv.llm.application.worker;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedPage;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagJobState;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SectionContent;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SourceType;
import ar.edu.utn.frc.tup.piv.llm.infrastructure.rag.HtmlDocumentExtractionAdapter;
import ar.edu.utn.frc.tup.piv.llm.infrastructure.rag.markdown.MarkdownExtractionAdapter;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Extrae secciones con los parsers reales (Jsoup y CommonMark), sin mocks. */
class SectionMaterialExtractorRealAdaptersTest {

  private final SectionMaterialExtractor extractor =
      new SectionMaterialExtractor(new HtmlDocumentExtractionAdapter(), new MarkdownExtractionAdapter());

  private static RagIngestionJob job(String text, String format) {
    return new RagIngestionJob(
        new RagIngestionJob.Identity(UUID.randomUUID(), UUID.randomUUID()),
        new RagIngestionJob.Source(
            "sec-1", SourceType.SECTION, null, null, 1, new RagIngestionJob.Correlation("tp", "req")),
        new RagIngestionJob.Progress(RagJobState.QUEUED, 0, null, null),
        SectionContent.of(text, format));
  }

  @Test
  void htmlWithAForeignMetaCharsetIsNotReDecoded() {
    String html = "<html><head><meta http-equiv=\"Content-Type\" content=\"text/html; charset=windows-1252\">"
        + "</head><body><h2>Introducci\u00f3n</h2><p>La secci\u00f3n explica el patr\u00f3n.</p></body></html>";

    List<ExtractedPage> pages = extractor.extract(job(html, "HTML"));

    assertThat(pages).isNotEmpty();
    String text = pages.stream().map(ExtractedPage::text).reduce("", (a, b) -> a + "\n" + b);
    assertThat(text).contains("secci\u00f3n").contains("Introducci\u00f3n").doesNotContain("\u00c3");
  }

  @Test
  void markdownIsSplitByHeadings() {
    List<ExtractedPage> pages =
        extractor.extract(job("# Uno\n\nTexto uno\n\n# Dos\n\nTexto dos", "MARKDOWN"));

    assertThat(pages).hasSize(2);
    assertThat(pages.get(0).text()).contains("Uno").contains("Texto uno");
  }
}
