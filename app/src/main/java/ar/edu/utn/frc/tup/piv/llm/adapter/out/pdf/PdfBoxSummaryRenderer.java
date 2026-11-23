package ar.edu.utn.frc.tup.piv.llm.adapter.out.pdf;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.SummaryPdfRendererPort;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.PdfConfig;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.PdfContent;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDDocumentInformation;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.springframework.stereotype.Component;

/** Maqueta el PDF de un resumen del cuaderno con PDFBox (SDD 22, D8): portada
 * opcional, índice opcional (desde tres hojas), cada sección con su título y su
 * cuerpo en Markdown acotado, y al final las fuentes consultadas. Sin imágenes
 * ni datos personales en los metadatos. */
@Component
public class PdfBoxSummaryRenderer implements SummaryPdfRendererPort {
  /** Leyenda de la portada. */
  static final String COVER_NOTE = "Resumen generado con el profesor del cuaderno";
  /** Título de la lista de fuentes. */
  static final String SOURCES_TITLE = "Fuentes consultadas";
  /** Título del índice. */
  static final String TOC_TITLE = "Índice";
  /** Título del documento sin portada, respecto del cuerpo. */
  private static final float TITLE_SCALE = 1.8f;
  /** Título en la portada, respecto del cuerpo. */
  private static final float COVER_TITLE_SCALE = 2.4f;
  /** Dónde empieza la portada, como parte de la altura útil. */
  private static final float COVER_TOP = 0.35f;
  /** Título de una sección y de la lista de fuentes. */
  private static final float SECTION_TITLE_SCALE = 1.4f;
  /** Subtítulo dentro de una sección. */
  private static final float SUBHEADING_SCALE = 1.15f;
  /** Título del índice. */
  private static final float TOC_TITLE_SCALE = 1.6f;
  /** Espacio antes de una sección y después del título del índice. */
  private static final float SECTION_SPACE = 0.6f;
  /** Espacio después de un título. */
  private static final float SMALL_SPACE = 0.3f;
  /** Espacio después de un párrafo. */
  private static final float PARAGRAPH_SPACE = 0.4f;
  /** Cuánto más chico va el código. */
  private static final float CODE_SHRINK = 1.5f;
  /** Productor de los metadatos. */
  private static final String PRODUCER = "llm-service";
  /** Formato de la fecha de la portada. */
  private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy");

  /** Productor que queda en los metadatos, sin datos personales. */
  private final String producer;

  /** Fija el productor de los metadatos. */
  public PdfBoxSummaryRenderer() {
    this.producer = PRODUCER;
  }

  /** {@inheritDoc} */
  @Override
  public Rendered render(PdfContent content, PdfConfig config, LocalDate date) {
    try (PDDocument document = new PDDocument()) {
      PDDocumentInformation info = document.getDocumentInformation();
      info.setTitle(content.title());
      info.setProducer(producer);
      float body = config.fontSize().points();
      List<Entry> entries = new ArrayList<>();
      Optional<PDPage> toc;
      int firstNumbered;
      try (PdfLayout layout = new PdfLayout(document, sizeOf(config))) {
        if (config.cover()) {
          cover(layout, content, date, body);
        }
        toc = config.toc() ? Optional.of(layout.newPage()) : Optional.empty();
        layout.newPage();
        firstNumbered = layout.pageNumber();
        if (!config.cover()) {
          layout.text(List.of(new PdfMarkdown.Run(content.title(), PdfMarkdown.Style.BOLD)), body * TITLE_SCALE, "");
          layout.space(body);
        }
        for (PdfContent.Section section : content.sections()) {
          entries.add(new Entry(section.title(), layout.pageNumber()));
          section(layout, section, body);
        }
        if (config.sourcesList() && !content.sources().isEmpty()) {
          entries.add(new Entry(SOURCES_TITLE, layout.pageNumber()));
          sources(layout, content.sources(), body);
        }
      }
      if (toc.isPresent()) {
        index(document, toc.get(), config, entries, body);
      }
      try (PdfLayout footers = new PdfLayout(document, sizeOf(config))) {
        for (int i = firstNumbered - 1; i < document.getNumberOfPages(); i++) {
          footers.footer(document.getPage(i), i + 1);
        }
      }
      var out = new ByteArrayOutputStream();
      document.save(out);
      return new Rendered(out.toByteArray(), document.getNumberOfPages());
    } catch (IOException failure) {
      throw new UncheckedIOException("No se pudo armar el PDF", failure);
    }
  }

  private static void cover(PdfLayout layout, PdfContent content, LocalDate date, float body) throws IOException {
    layout.newPage();
    layout.moveTo(COVER_TOP);
    layout.text(List.of(new PdfMarkdown.Run(content.title(), PdfMarkdown.Style.BOLD)), body * COVER_TITLE_SCALE, "");
    layout.space(body);
    layout.text(List.of(new PdfMarkdown.Run(COVER_NOTE, PdfMarkdown.Style.PLAIN)), body, "");
    layout.text(List.of(new PdfMarkdown.Run(DATE.format(date), PdfMarkdown.Style.PLAIN)), body, "");
    if (!content.sources().isEmpty()) {
      layout.space(body * 2);
      layout.text(List.of(new PdfMarkdown.Run("Basado en " + content.sources().size() + " fuentes",
          PdfMarkdown.Style.ITALIC)), body - 1, "");
    }
  }

  private static void section(PdfLayout layout, PdfContent.Section section, float body) throws IOException {
    layout.space(body * SECTION_SPACE);
    layout.text(List.of(new PdfMarkdown.Run(section.title(), PdfMarkdown.Style.BOLD)), body * SECTION_TITLE_SCALE, "");
    layout.space(body * SMALL_SPACE);
    for (PdfMarkdown.Block block : PdfMarkdown.blocks(section.markdown())) {
      switch (block.kind()) {
        case HEADING -> {
          layout.space(body * SMALL_SPACE);
          layout.text(block.runs(), body * SUBHEADING_SCALE, "");
        }
        case PARAGRAPH -> {
          layout.text(block.runs(), body, "");
          layout.space(body * PARAGRAPH_SPACE);
        }
        case ITEM -> layout.text(block.runs(), body, block.marker());
        default -> layout.raw(block.runs().get(0).text(), body - CODE_SHRINK);
      }
    }
  }

  private static void sources(PdfLayout layout, List<String> sources, float body) throws IOException {
    layout.space(body);
    layout.text(List.of(new PdfMarkdown.Run(SOURCES_TITLE, PdfMarkdown.Style.BOLD)), body * SECTION_TITLE_SCALE, "");
    layout.space(body * SMALL_SPACE);
    for (int i = 0; i < sources.size(); i++) {
      layout.text(List.of(new PdfMarkdown.Run(sources.get(i), PdfMarkdown.Style.PLAIN)), body - 1,
          "[" + (i + 1) + "]");
    }
  }

  // El índice se escribe al final, en la hoja que se reservó, con las hojas reales.
  private static void index(PDDocument document, PDPage toc, PdfConfig config, List<Entry> entries, float body)
      throws IOException {
    try (PdfLayout layout = new PdfLayout(document, sizeOf(config))) {
      layout.openOn(toc);
      layout.text(List.of(new PdfMarkdown.Run(TOC_TITLE, PdfMarkdown.Style.BOLD)), body * TOC_TITLE_SCALE, "");
      layout.space(body * SECTION_SPACE);
      for (Entry entry : entries) {
        layout.entry(entry.title(), String.valueOf(entry.page()), body);
      }
    }
  }

  private static PDRectangle sizeOf(PdfConfig config) {
    return config.pageSize() == PdfConfig.PageSize.LETTER ? PDRectangle.LETTER : PDRectangle.A4;
  }

  /** @param title título de la entrada
   * @param page hoja donde empieza */
  private record Entry(String title, int page) { }
}
