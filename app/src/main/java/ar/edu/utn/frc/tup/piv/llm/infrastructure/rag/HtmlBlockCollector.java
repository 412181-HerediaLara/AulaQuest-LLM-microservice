package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;
import org.jsoup.select.Elements;

/** Recorre el DOM en orden y produce bloques de texto sin duplicar elementos
 * anidados. Conserva listas, tablas y bloques preformateados. Marca una sola
 * vez los elementos con bloques descendientes, así el costo es lineal. La
 * profundidad ya fue validada por {@link HtmlDomRules#requireShallow}. */
final class HtmlBlockCollector {

  /** Prefijo de un ítem de lista. */
  private static final String LIST_ITEM_PREFIX = "- ";

  /** Bloques recolectados, en orden de documento. */
  private final List<HtmlTextExtractor.Block> blocks = new ArrayList<>();

  /** Elementos que contienen algún bloque entre sus descendientes. */
  private final Set<Element> withBlockDescendant =
      Collections.newSetFromMap(new IdentityHashMap<>());

  private HtmlBlockCollector(Element container) {
    // Orden inverso de documento: cada elemento se visita después de sus
    // descendientes, así que al llegar a él ya se sabe si contiene un bloque.
    Elements all = container.getAllElements();
    for (int i = all.size() - 1; i > 0; i--) {
      Element element = all.get(i);
      if (HtmlDomRules.isBlockElement(element) || withBlockDescendant.contains(element)) {
        withBlockDescendant.add(element.parent());
      }
    }
  }

  /** @param container contenedor principal
   * @return bloques de texto y encabezados en orden */
  static List<HtmlTextExtractor.Block> collect(Element container) {
    HtmlBlockCollector collector = new HtmlBlockCollector(container);
    collector.walk(container);
    return collector.blocks;
  }

  private void walk(Element parent) {
    StringBuilder inline = new StringBuilder();
    for (Node node : parent.childNodes()) {
      if (node instanceof TextNode text) {
        inline.append(text.text());
      } else if (node instanceof Element element) {
        if (isContainer(element)) {
          flushInline(inline);
          collectElement(element);
        } else {
          appendInline(element, inline);
        }
      }
    }
    flushInline(inline);
  }

  private void collectElement(Element element) {
    String tag = element.normalName();
    if (HtmlDomRules.isHeading(tag)) {
      addHeading(HtmlDomRules.headingLevel(tag), HtmlTextCleaner.clean(element.text()));
      return;
    }
    switch (tag) {
      case "pre" -> addParagraph(HtmlTextCleaner.cleanPre(element.wholeText()));
      case "tr" -> addParagraph(HtmlTableRenderer.row(element));
      case "li" -> collectListItem(element);
      case "p", "blockquote", "dt", "dd", "figcaption", "caption", "summary", "legend",
          "th", "td" -> {
        addParagraph(inlineText(element));
        collectBlockChildren(element);
      }
      default -> walk(element);
    }
  }

  private void collectListItem(Element item) {
    String text = inlineText(item);
    if (!text.isBlank()) {
      addParagraph(LIST_ITEM_PREFIX + text);
    }
    collectBlockChildren(item);
  }

  private void collectBlockChildren(Element parent) {
    for (Node child : parent.childNodes()) {
      if (child instanceof Element element && isContainer(element)) {
        collectElement(element);
      }
    }
  }

  private boolean isContainer(Element element) {
    return HtmlDomRules.isBlockElement(element) || withBlockDescendant.contains(element);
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

  private void flushInline(StringBuilder inline) {
    addParagraph(HtmlTextCleaner.clean(inline.toString()));
    inline.setLength(0);
  }

  private void addHeading(int level, String text) {
    if (!text.isBlank()) {
      blocks.add(new HtmlTextExtractor.Block(level, text));
    }
  }

  private void addParagraph(String text) {
    if (!text.isBlank()) {
      blocks.add(new HtmlTextExtractor.Block(HtmlDomRules.NOT_A_HEADING, text));
    }
  }
}
