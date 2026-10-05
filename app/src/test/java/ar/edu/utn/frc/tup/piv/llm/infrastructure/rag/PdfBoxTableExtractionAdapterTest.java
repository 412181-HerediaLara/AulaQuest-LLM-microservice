package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedTable;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;

class PdfBoxTableExtractionAdapterTest {

  private final PdfBoxTableExtractionAdapter adapter = new PdfBoxTableExtractionAdapter();

  @Test
  void extractsTheCellsOfARuledTwoByTwoTable() throws Exception {
    List<ExtractedTable> tables = adapter.extract(ruledTwoByTwoTable());

    assertThat(tables).hasSize(1);
    ExtractedTable table = tables.get(0);
    assertThat(table.pageNumber()).isEqualTo(1);
    assertThat(table.rows()).hasSize(2);
    assertThat(table.rows().get(0)).containsExactly("A", "B");
    assertThat(table.rows().get(1)).containsExactly("C", "D");
    assertThat(table.markdown()).contains("| A | B |").contains("| --- | --- |");
  }

  @Test
  void aPageWithoutRuledLinesHasNoTables() throws Exception {
    assertThat(adapter.extract(pdfWithText("sin tablas"))).isEmpty();
  }

  @Test
  void aTableWithThinRectBordersHasNoPhantomRows() throws Exception {
    List<ExtractedTable> tables = adapter.extract(thinRectBorderTable());

    assertThat(tables).hasSize(1);
    assertThat(tables.get(0).rows()).hasSize(2);
    assertThat(tables.get(0).rows().get(0)).containsExactly("A", "B");
    assertThat(tables.get(0).rows().get(1)).containsExactly("C", "D");
  }

  @Test
  void aRotatedPageStillExtractsTheTable() throws Exception {
    List<ExtractedTable> tables = adapter.extract(rotatedTable());

    assertThat(tables).hasSize(1);
    assertThat(tables.get(0).rows()).hasSize(2);
    assertThat(tables.get(0).rows().get(0)).containsExactly("A", "B");
    assertThat(tables.get(0).rows().get(1)).containsExactly("C", "D");
  }

  @Test
  void aPageWithOffsetMediaBoxStillExtractsTheTable() throws Exception {
    List<ExtractedTable> tables = adapter.extract(offsetMediaBoxTable());

    assertThat(tables).hasSize(1);
    assertThat(tables.get(0).rows()).hasSize(2);
    assertThat(tables.get(0).rows().get(0)).containsExactly("A", "B");
    assertThat(tables.get(0).rows().get(1)).containsExactly("C", "D");
  }

  @Test
  void nonPdfOrInvalidBytesYieldNoTables() {
    assertThat(adapter.extract(null)).isEmpty();
    assertThat(adapter.extract(new byte[0])).isEmpty();
    assertThat(adapter.extract("no soy pdf".getBytes())).isEmpty();
  }

  @Test
  void anExtractedTableRejectsEmptyRows() {
    assertThatThrownBy(() -> new ExtractedTable(1, List.of(), "x"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("fila");
  }

  private byte[] pdfWithText(String text) throws IOException {
    try (PDDocument document = new PDDocument()) {
      PDPage page = new PDPage();
      document.addPage(page);
      try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
        stream.beginText();
        stream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
        stream.newLineAtOffset(50, 700);
        stream.showText(text);
        stream.endText();
      }
      return save(document);
    }
  }

  private byte[] ruledTwoByTwoTable() throws IOException {
    float[] columns = {100, 300, 500};
    float[] rows = {400, 500, 600};
    try (PDDocument document = new PDDocument()) {
      PDPage page = new PDPage();
      document.addPage(page);
      try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
        for (float y : rows) {
          stream.moveTo(columns[0], y);
          stream.lineTo(columns[columns.length - 1], y);
          stream.stroke();
        }
        for (float x : columns) {
          stream.moveTo(x, rows[0]);
          stream.lineTo(x, rows[rows.length - 1]);
          stream.stroke();
        }
        PDType1Font font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
        writeCell(stream, font, "A", 150, 540);
        writeCell(stream, font, "B", 350, 540);
        writeCell(stream, font, "C", 150, 440);
        writeCell(stream, font, "D", 350, 440);
      }
      return save(document);
    }
  }

  private void writeCell(
      PDPageContentStream stream, PDType1Font font, String text, float x, float y)
      throws IOException {
    stream.beginText();
    stream.setFont(font, 12);
    stream.newLineAtOffset(x, y);
    stream.showText(text);
    stream.endText();
  }

  private byte[] thinRectBorderTable() throws IOException {
    float[] columns = {100, 300, 500};
    float[] rows = {400, 500, 600};
    try (PDDocument document = new PDDocument()) {
      PDPage page = new PDPage();
      document.addPage(page);
      try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
        for (float y : rows) {
          stream.addRect(columns[0], y, columns[columns.length - 1] - columns[0], 1);
          stream.fill();
        }
        for (float x : columns) {
          stream.addRect(x, rows[0], 1, rows[rows.length - 1] - rows[0]);
          stream.fill();
        }
        PDType1Font font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
        writeCell(stream, font, "A", 150, 540);
        writeCell(stream, font, "B", 350, 540);
        writeCell(stream, font, "C", 150, 440);
        writeCell(stream, font, "D", 350, 440);
      }
      return save(document);
    }
  }

  private byte[] rotatedTable() throws IOException {
    try (PDDocument document = Loader.loadPDF(ruledTwoByTwoTable())) {
      document.getPage(0).setRotation(90);
      return save(document);
    }
  }

  private byte[] offsetMediaBoxTable() throws IOException {
    float[] columns = {100, 300, 500};
    float[] rows = {400, 500, 600};
    try (PDDocument document = new PDDocument()) {
      PDPage page = new PDPage();
      page.setMediaBox(new PDRectangle(50, 50, 612, 792));
      document.addPage(page);
      try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
        for (float y : rows) {
          stream.moveTo(columns[0], y);
          stream.lineTo(columns[columns.length - 1], y);
          stream.stroke();
        }
        for (float x : columns) {
          stream.moveTo(x, rows[0]);
          stream.lineTo(x, rows[rows.length - 1]);
          stream.stroke();
        }
        PDType1Font font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
        writeCell(stream, font, "A", 150, 540);
        writeCell(stream, font, "B", 350, 540);
        writeCell(stream, font, "C", 150, 440);
        writeCell(stream, font, "D", 350, 440);
      }
      return save(document);
    }
  }

  private byte[] save(PDDocument document) throws IOException {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    document.save(out);
    return out.toByteArray();
  }
}
