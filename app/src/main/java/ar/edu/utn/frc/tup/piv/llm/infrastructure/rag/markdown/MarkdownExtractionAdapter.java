package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag.markdown;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedPage;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MarkdownExtractionPort;
import java.util.ArrayList;
import java.util.List;
import org.commonmark.node.BlockQuote;
import org.commonmark.node.BulletList;
import org.commonmark.node.Code;
import org.commonmark.node.Document;
import org.commonmark.node.FencedCodeBlock;
import org.commonmark.node.HardLineBreak;
import org.commonmark.node.Heading;
import org.commonmark.node.HtmlBlock;
import org.commonmark.node.HtmlInline;
import org.commonmark.node.Image;
import org.commonmark.node.IndentedCodeBlock;
import org.commonmark.node.Link;
import org.commonmark.node.ListItem;
import org.commonmark.node.Node;
import org.commonmark.node.OrderedList;
import org.commonmark.node.Paragraph;
import org.commonmark.node.SoftLineBreak;
import org.commonmark.node.Text;
import org.commonmark.node.ThematicBreak;
import org.commonmark.parser.Parser;
import org.springframework.stereotype.Component;

/** Extrae un Markdown con CommonMark y lo parte por secciones de encabezado.
 * El parser es un detalle de infraestructura; el dominio solo ve
 * {@link ExtractedPage}. No interpreta HTML ni ejecuta nada: el HTML embebido
 * se descarta. */
@Component
public final class MarkdownExtractionAdapter implements MarkdownExtractionPort {

  /** Parser de CommonMark compartido: es stateless y thread-safe. */
  private static final Parser PARSER = Parser.builder().build();

  @Override
  public List<ExtractedPage> extract(
      String markdown, String sourcePath, String sourceRevision) {
    if (markdown == null || markdown.isBlank()) {
      return List.of();
    }
    Node document = PARSER.parse(markdown);
    List<Section> sections = new ArrayList<>();
    StringBuilder body = new StringBuilder();
    List<String> headings = new ArrayList<>();
    for (Node node = document.getFirstChild(); node != null; node = node.getNext()) {
      if (node instanceof Heading heading) {
        flush(sections, headings, body);
        updateHeadings(headings, heading);
      } else {
        render(node, body);
      }
    }
    flush(sections, headings, body);

    List<ExtractedPage> pages = new ArrayList<>(sections.size());
    for (int i = 0; i < sections.size(); i++) {
      Section section = sections.get(i);
      String text = (section.title().isBlank() ? "" : section.title() + "\n\n")
          + section.body().strip();
      if (!text.isBlank()) {
        pages.add(ExtractedPage.deRepositorio(i + 1, text, sourcePath, sourceRevision));
      }
    }
    return pages;
  }

  /** @param sections acumulador de secciones
   * @param headings pila de encabezados activos
   * @param body cuerpo de la sección en curso */
  private static void flush(List<Section> sections, List<String> headings, StringBuilder body) {
    String text = body.toString().strip();
    if (!text.isEmpty()) {
      sections.add(new Section(String.join(" > ", headings), text));
    }
    body.setLength(0);
  }

  /** @param headings pila de encabezados activos
   * @param heading encabezado encontrado */
  private static void updateHeadings(List<String> headings, Heading heading) {
    int level = Math.max(1, heading.getLevel());
    while (headings.size() >= level) {
      headings.remove(headings.size() - 1);
    }
    String title = literal(heading);
    headings.add(title.isBlank() ? "Sección" : title);
  }

  /** @param node nodo a renderizar
   * @param out buffer de salida */
  private static void render(Node node, StringBuilder out) {
    if (node instanceof Text text) {
      out.append(text.getLiteral());
    } else if (node instanceof Code code) {
      out.append('`').append(code.getLiteral()).append('`');
    } else if (node instanceof FencedCodeBlock code) {
      out.append("\n```\n").append(code.getLiteral()).append("```\n");
    } else if (node instanceof IndentedCodeBlock code) {
      out.append("\n```\n").append(code.getLiteral()).append("```\n");
    } else if (node instanceof SoftLineBreak || node instanceof HardLineBreak) {
      out.append('\n');
    } else if (node instanceof Paragraph) {
      renderChildren(node, out);
      out.append("\n\n");
    } else if (node instanceof ListItem) {
      out.append("\n- ");
      renderChildren(node, out);
    } else if (node instanceof BulletList || node instanceof OrderedList
        || node instanceof BlockQuote || node instanceof Document) {
      renderChildren(node, out);
    } else if (node instanceof Link) {
      renderChildren(node, out);
    } else if (node instanceof Image || node instanceof HtmlBlock
        || node instanceof HtmlInline || node instanceof ThematicBreak) {
      // Se descarta: una imagen no aporta texto recuperable y el HTML no se confía.
      return;
    } else {
      renderChildren(node, out);
    }
  }

  /** @param node nodo padre
   * @param out buffer de salida */
  private static void renderChildren(Node node, StringBuilder out) {
    for (Node child = node.getFirstChild(); child != null; child = child.getNext()) {
      render(child, out);
    }
  }

  /** @param node nodo de encabezado
   * @return el texto plano del encabezado */
  private static String literal(Node node) {
    StringBuilder out = new StringBuilder();
    renderChildren(node, out);
    return out.toString().strip();
  }

  /** @param title título de la sección
   * @param body cuerpo de la sección */
  private record Section(String title, String body) { }
}
