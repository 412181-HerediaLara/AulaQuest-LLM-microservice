package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedPage;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.HtmlDocumentExtractionPort;
import java.util.ArrayList;
import java.util.List;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.springframework.stereotype.Component;

/** Adaptador Jsoup de {@link HtmlDocumentExtractionPort}: extrae el texto
 * principal de un archivo HTML y lo parte por secciones de encabezado, igual
 * que el Markdown editable. No ejecuta scripts ni resuelve recursos; el
 * ocultamiento por estilos se filtra solo de forma inline y best-effort. */
@Component
public final class HtmlDocumentExtractionAdapter implements HtmlDocumentExtractionPort {

  /** Separador entre los niveles de la pila de encabezados. */
  private final String headingSeparator;

  /** Crea el adaptador con el separador de títulos de cita. */
  public HtmlDocumentExtractionAdapter() {
    this.headingSeparator = " > ";
  }

  @Override
  public List<ExtractedPage> extract(byte[] content) {
    Document document = HtmlTextCleaner.parse(content);
    HtmlTextCleaner.stripNoise(document);
    Element container = HtmlTextCleaner.mainContainer(document);
    List<Section> sections = split(HtmlTextExtractor.blocks(container));

    List<ExtractedPage> pages = new ArrayList<>(sections.size());
    for (Section section : sections) {
      String text = section.title().isBlank()
          ? section.body()
          : section.title() + "\n\n" + section.body();
      if (!text.isBlank()) {
        pages.add(new ExtractedPage(pages.size() + 1, text));
      }
    }
    return pages;
  }

  /** @param blocks bloques en orden de documento
   * @return secciones cerradas por cada encabezado */
  private List<Section> split(List<HtmlTextExtractor.Block> blocks) {
    List<Section> sections = new ArrayList<>();
    List<String> headings = new ArrayList<>();
    StringBuilder body = new StringBuilder();
    for (HtmlTextExtractor.Block block : blocks) {
      if (block.isHeading()) {
        flush(sections, headings, body);
        updateHeadings(headings, block);
      } else {
        append(body, block.text());
      }
    }
    flush(sections, headings, body);
    return sections;
  }

  private void flush(List<Section> sections, List<String> headings, StringBuilder body) {
    String text = body.toString();
    if (!text.isBlank()) {
      sections.add(new Section(String.join(headingSeparator, headings), text));
    }
    body.setLength(0);
  }

  private static void updateHeadings(List<String> headings, HtmlTextExtractor.Block heading) {
    int level = heading.headingLevel();
    while (headings.size() >= level) {
      headings.remove(headings.size() - 1);
    }
    String title = heading.text();
    headings.add(title.isBlank() ? "Sección" : title);
  }

  private static void append(StringBuilder body, String text) {
    if (text.isBlank()) {
      return;
    }
    if (!body.isEmpty()) {
      body.append("\n\n");
    }
    body.append(text);
  }

  /** @param title pila de encabezados de la sección
   * @param body texto de la sección */
  private record Section(String title, String body) { }
}
