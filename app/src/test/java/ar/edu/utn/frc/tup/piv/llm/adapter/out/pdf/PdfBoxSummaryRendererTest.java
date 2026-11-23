package ar.edu.utn.frc.tup.piv.llm.adapter.out.pdf;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.notebook.PdfConfig;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.PdfContent;
import java.io.IOException;
import java.time.LocalDate;
import java.util.List;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;

class PdfBoxSummaryRendererTest {

  private final PdfBoxSummaryRenderer renderer = new PdfBoxSummaryRenderer();

  private static PdfContent content(int paragraphs) {
    String body = String.join("\n\n", java.util.Collections.nCopies(paragraphs,
        "Un microservicio es **dueño** de sus datos y se *despliega* solo, con `kafka` [1]."));
    return new PdfContent("Microservicios → Kafka", List.of(
        new PdfContent.Section("Qué es", "### Idea\n" + body + "\n\n- uno\n- dos\n1. paso\n\n| a | b |\n|---|---|\n"
            + "| c | d |\n\n```\nint x = 1;\n```\n> cita\n---", false),
        new PdfContent.Section("Seguridad", "Tus fuentes no cubren este tema.", true)),
        List.of("Apunte (p. 2)", "Clase 3"));
  }

  private static String text(byte[] pdf) throws IOException {
    try (var document = Loader.loadPDF(pdf)) {
      return new PDFTextStripper().getText(document);
    }
  }

  @Test
  void rendersCoverIndexSectionsAndSources() throws IOException {
    var config = new PdfConfig("Microservicios", 3, PdfConfig.PageSize.A4, PdfConfig.FontSize.NORMAL, true, true,
        true, List.of());

    var rendered = renderer.render(content(3), config, LocalDate.of(2026, 11, 22));
    String text = text(rendered.bytes());

    assertThat(rendered.pages()).isGreaterThanOrEqualTo(3);
    assertThat(text).contains(PdfBoxSummaryRenderer.COVER_NOTE, "22/11/2026", PdfBoxSummaryRenderer.TOC_TITLE,
        "Qué es", "Seguridad", PdfBoxSummaryRenderer.SOURCES_TITLE, "Clase 3", "->", "int x = 1;");
    assertThat(text).doesNotContain("**", "```");
  }

  @Test
  void withoutCoverIndexOrSourcesTheTitleOpensTheFirstPageAndLongTextAddsPages() throws IOException {
    var config = new PdfConfig("Microservicios", 1, PdfConfig.PageSize.LETTER, PdfConfig.FontSize.LARGE, false,
        false, false, List.of());

    var shortPdf = renderer.render(content(1), config, LocalDate.of(2026, 1, 2));
    var longPdf = renderer.render(content(60), config, LocalDate.of(2026, 1, 2));
    String text = text(shortPdf.bytes());

    assertThat(text).contains("Microservicios").doesNotContain(PdfBoxSummaryRenderer.SOURCES_TITLE,
        PdfBoxSummaryRenderer.COVER_NOTE);
    assertThat(longPdf.pages()).isGreaterThan(shortPdf.pages());
  }

  @Test
  void replacesWhatTheStandardFontsCannotWrite() {
    try (var document = new org.apache.pdfbox.pdmodel.PDDocument();
        var layout = new PdfLayout(document, org.apache.pdfbox.pdmodel.common.PDRectangle.A4)) {
      assertThat(layout.safe("año ≥ 3 ✓ 漢 \u0001", PdfMarkdown.Style.PLAIN)).isEqualTo("año >= 3 v ? ");
    } catch (IOException impossible) {
      throw new AssertionError(impossible);
    }
  }

  @Test
  void parsesTheMarkdownSubset() {
    var blocks = PdfMarkdown.blocks("# T\nuno\ndos\n\n* a\n2) b\n```\ncode\n```");

    assertThat(blocks).extracting(PdfMarkdown.Block::kind).containsExactly(PdfMarkdown.Kind.HEADING,
        PdfMarkdown.Kind.PARAGRAPH, PdfMarkdown.Kind.ITEM, PdfMarkdown.Kind.ITEM, PdfMarkdown.Kind.CODE);
    assertThat(blocks.get(3).marker()).isEqualTo("2.");
    assertThat(PdfMarkdown.runs("a __b__ _c_ `d`")).extracting(PdfMarkdown.Run::style).containsExactly(
        PdfMarkdown.Style.PLAIN, PdfMarkdown.Style.BOLD, PdfMarkdown.Style.PLAIN, PdfMarkdown.Style.ITALIC,
        PdfMarkdown.Style.PLAIN, PdfMarkdown.Style.CODE);
  }
}
