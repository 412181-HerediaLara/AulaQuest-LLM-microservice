package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import java.util.ArrayList;
import java.util.List;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;

/** Recorre el DOM en orden y produce bloques de texto sin duplicar elementos
 * anidados. Conserva listas, tablas y bloques preformateados. */
final class HtmlBlockCollector {

  /** Prefijo de un ítem de lista. */
  private static final String LIST_ITEM_PREFIX = "- ";

  /** Constructor privado: la clase solo expone comportamiento estático. */
  private HtmlBlockCollector() {
  }

  /** @param container contenedor principal
   * @return bloques de texto y encabezados en orden */
  static List<HtmlTextExtractor.Block> collect(Element container) {
    List<HtmlTextExtractor.Block> blocks = new ArrayList<>();
    collect(container, blocks);
    return blocks;
  }

  private static void collect(Element parent, List<HtmlTextExtractor.Block> blocks) {
    StringBuilder inline = new StringBuilder();
    for (Node node : parent.childNodes()) {
      if (node instanceof TextNode text) {
        inline.append(text.text());
      } else if (node instanceof Element element) {
        if (HtmlDomRules.isBlockElement(element) || hasBlockDescendant(element)) {
          flushInline(blocks, inline);
          collectElement(element, blocks);
        } else {
          appendInline(element, inline);
        }
      }
    }
    flushInline(blocks, inline);
  }

  private static void collectElement(Element element, List<HtmlTextExtractor.Block> blocks) {
    String tag = element.normalName();
    if (HtmlDomRules.isHeading(tag)) {
      addHeading(blocks, HtmlDomRules.headingLevel(tag), HtmlTextCleaner.clean(element.text()));
      return;
    }
    switch (tag) {
      case "pre" -> addParagraph(blocks, HtmlTextCleaner.cleanPre(element.wholeText()));
      case "tr" -> addParagraph(blocks, HtmlTableRenderer.row(element));
      case "li" -> collectListItem(element, blocks);
      case "p", "blockquote", "dt", "dd", "figcaption", "caption", "summary", "legend",
          "th", "td" -> {
        addParagraph(blocks, inlineText(element));
        collectBlockChildren(element, blocks);
      }
      default -> collect(element, blocks);
    }
  }

  private static void collectListItem(
      Element item, List<HtmlTextExtractor.Block> blocks) {
    String text = inlineText(item);
    if (!text.isBlank()) {
      addParagraph(blocks, LIST_ITEM_PREFIX + text);
    }
    collectBlockChildren(item, blocks);
  }

  private static void collectBlockChildren(
      Element parent, List<HtmlTextExtractor.Block> blocks) {
    for (Node child : parent.childNodes()) {
      if (child instanceof Element element
          && (HtmlDomRules.isBlockElement(element) || hasBlockDescendant(element))) {
        collectElement(element, blocks);
      }
    }
  }

  private static boolean hasBlockDescendant(Element element) {
    for (Element child : element.children()) {
      if (HtmlDomRules.isBlockElement(child) || hasBlockDescendant(child)) {
        return true;
      }
    }
    return false;
  }

  private static String inlineText(Element element) {
    StringBuilder out = new StringBuilder();
    appendInline(element, out);
    return HtmlTextCleaner.clean(out.toString());
  }

  private static void appendInline(Element element, StringBuilder out) {
    for (Node child : element.childNodes()) {
      if (child instanceof TextNode text) {
        out.append(text.text());
      } else if (child instanceof Element nested) {
        if ("br".equals(nested.normalName()) || HtmlDomRules.isBlockElement(nested)) {
          out.append(' ');
        } else {
          appendInline(nested, out);
        }
      }
    }
  }

  private static void flushInline(
      List<HtmlTextExtractor.Block> blocks, StringBuilder inline) {
    addParagraph(blocks, HtmlTextCleaner.clean(inline.toString()));
    inline.setLength(0);
  }

  private static void addHeading(
      List<HtmlTextExtractor.Block> blocks, int level, String text) {
    if (!text.isBlank()) {
      blocks.add(new HtmlTextExtractor.Block(level, text));
    }
  }

  private static void addParagraph(
      List<HtmlTextExtractor.Block> blocks, String text) {
    if (!text.isBlank()) {
      blocks.add(new HtmlTextExtractor.Block(HtmlDomRules.NOT_A_HEADING, text));
    }
  }
}
