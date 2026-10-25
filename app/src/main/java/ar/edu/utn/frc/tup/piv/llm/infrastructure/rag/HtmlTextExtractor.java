package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.InvalidDocumentSourceException;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;

/** Extrae texto de un DOM HTML sin ejecutar scripts ni resolver recursos.
 * Es el criterio único de limpieza para LINK y para un archivo HTML (FILE):
 * descarta ruido, contenido oculto explícito (atributos y estilos inline) y
 * fragmentos no textuales, y normaliza lo que queda para el chunker. */
final class HtmlTextExtractor {

  /** Contenedores y elementos no textuales que nunca llegan al índice. */
  private static final String NOISE_SELECTOR =
      "head, nav, footer, aside, header, form, script, style, noscript, template, iframe, svg,"
          + " canvas, .ads, .advertisement, .menu, [hidden]";

  /** Atributo que marca contenido explícitamente oculto. */
  private static final String ARIA_HIDDEN_SELECTOR = "[aria-hidden]";

  /** Atributo de estilos inline; se filtra el ocultamiento best-effort. */
  private static final String STYLE_SELECTOR = "[style]";

  /** Valor del atributo {@code aria-hidden} que oculta el subárbol. */
  private static final String ARIA_HIDDEN_TRUE = "true";

  /** Estilo inline que oculta el elemento (sin motor CSS, solo best-effort). */
  private static final Pattern INVISIBLE_STYLE =
      Pattern.compile("display:none|visibility:hidden", Pattern.CASE_INSENSITIVE);

  /** Caracteres invisibles que no deben separar ni contaminar tokens. */
  private static final Pattern ZERO_WIDTH = Pattern.compile("[\\u200B\\u200C\\u200D\\uFEFF]");

  /** Etiquetas que delimitan un bloque y no se mezclan con el texto inline. */
  private static final Set<String> BLOCK_TAGS = Set.of(
      "address", "article", "aside", "blockquote", "body", "caption", "center", "dd", "details",
      "dialog", "dir", "div", "dl", "dt", "fieldset", "figcaption", "figure", "footer", "h1", "h2",
      "h3", "h4", "h5", "h6", "header", "hgroup", "hr", "html", "legend", "li", "main", "menu",
      "nav", "ol", "p", "pre", "search", "section", "summary", "table", "tbody", "td", "tfoot",
      "th", "thead", "tr", "ul");

  /** Longitud de una etiqueta de encabezado: h1..h6. */
  private static final int HEADING_TAG_LENGTH = 2;

  /** Prefijo de las etiquetas de encabezado. */
  private static final char HEADING_PREFIX = 'h';

  /** Primer dígito de encabezado admitido. */
  private static final char MIN_HEADING_DIGIT = '1';

  /** Último dígito de encabezado admitido. */
  private static final char MAX_HEADING_DIGIT = '6';

  /** Niveles de encabezado admitidos: h1..h6. */
  private static final int MIN_HEADING_LEVEL = 1;

  /** Nivel máximo de encabezado que abre una sección. */
  private static final int MAX_HEADING_LEVEL = 6;

  /** Nivel usado por un bloque que no es encabezado. */
  private static final int NOT_A_HEADING = 0;

  /** Separador entre las celdas de una fila de tabla. */
  private static final String CELL_SEPARATOR = " | ";

  /** Prefijo de un ítem de lista. */
  private static final String LIST_ITEM_PREFIX = "- ";

  /** Constructor privado: la clase solo expone comportamiento estático. */
  private HtmlTextExtractor() {
  }

  /** Parsea los bytes completos respetando BOM y {@code <meta charset>}, con
   * UTF-8 como fallback. Nunca hace red.
   * @param content bytes del archivo HTML
   * @return el DOM parseado */
  static Document parse(byte[] content) {
    if (content == null || content.length == 0) {
      return Jsoup.parse("");
    }
    try {
      return Jsoup.parse(new ByteArrayInputStream(content), null, "");
    } catch (IOException | RuntimeException unreadable) {
      throw new InvalidDocumentSourceException("El HTML no se pudo leer como texto", unreadable);
    }
  }

  /** Elimina ruido, contenido explícitamente oculto y estilos invisibles.
   * @param document DOM a limpiar, modificado en sitio */
  static void stripNoise(Document document) {
    document.select(NOISE_SELECTOR).remove();
    document.select(ARIA_HIDDEN_SELECTOR).stream()
        .filter(HtmlTextExtractor::isAriaHidden)
        .forEach(Element::remove);
    document.select(STYLE_SELECTOR).stream()
        .filter(HtmlTextExtractor::isStyleHidden)
        .forEach(Element::remove);
  }

  /** Prefiere el contenedor semántico más específico disponible.
   * @param document DOM ya limpio de ruido
   * @return article, luego main, luego body */
  static Element mainContainer(Document document) {
    Element article = document.selectFirst("article");
    if (article != null) {
      return article;
    }
    Element main = document.selectFirst("main");
    if (main != null) {
      return main;
    }
    Element body = document.body();
    return body == null ? document : body;
  }

  /** Recorre el contenedor en orden de documento y devuelve bloques sin
   * duplicar elementos anidados.
   * @param container contenedor principal
   * @return bloques de texto y encabezados en orden */
  static List<Block> blocks(Element container) {
    List<Block> blocks = new ArrayList<>();
    collect(container, blocks);
    return blocks;
  }

  /** @param document DOM original
   * @return el texto principal completo, sin secciones */
  static String mainText(Document document) {
    stripNoise(document);
    return join(blocks(mainContainer(document)));
  }

  /** @param blocks bloques en orden
   * @return los textos unidos por una línea en blanco */
  static String join(List<Block> blocks) {
    StringBuilder out = new StringBuilder();
    for (Block block : blocks) {
      append(out, block.text());
    }
    return out.toString();
  }

  /** @param raw texto crudo
   * @return texto normalizado, con espacios colapsados y sin invisibles */
  static String clean(String raw) {
    if (raw == null) {
      return "";
    }
    String text = removeInvisibles(raw)
        .replace("\r\n", "\n")
        .replace('\r', '\n')
        .replaceAll("[\\t\\x0B\\f]+", " ")
        .replaceAll(" +", " ")
        .replaceAll("\n{3,}", "\n\n")
        .replaceAll(" *\n *", "\n");
    return text.strip();
  }

  /** @param raw texto crudo de un {@code <pre>}
   * @return el texto con sus saltos e indentación, sin invisibles */
  static String cleanPre(String raw) {
    if (raw == null) {
      return "";
    }
    String[] lines = removeInvisibles(raw).replace("\r\n", "\n").replace('\r', '\n')
        .split("\n", -1);
    int start = 0;
    int end = lines.length;
    while (start < end && lines[start].isBlank()) {
      start++;
    }
    while (end > start && lines[end - 1].isBlank()) {
      end--;
    }
    StringBuilder out = new StringBuilder();
    for (int i = start; i < end; i++) {
      if (i > start) {
        out.append('\n');
      }
      out.append(lines[i].stripTrailing());
    }
    return out.toString();
  }

  private static void collect(Element parent, List<Block> blocks) {
    StringBuilder inline = new StringBuilder();
    for (Node node : parent.childNodes()) {
      if (node instanceof TextNode text) {
        inline.append(text.text());
      } else if (node instanceof Element element) {
        if (isBlockElement(element)) {
          flushInline(blocks, inline);
          collectElement(element, blocks);
        } else {
          appendInline(element, inline);
        }
      }
    }
    flushInline(blocks, inline);
  }

  private static void collectElement(Element element, List<Block> blocks) {
    String tag = element.normalName();
    if (isHeading(tag)) {
      addHeading(blocks, headingLevel(tag), clean(element.text()));
      return;
    }
    switch (tag) {
      case "pre" -> addParagraph(blocks, cleanPre(element.wholeText()));
      case "tr" -> addParagraph(blocks, tableRow(element));
      case "li" -> collectListItem(element, blocks);
      case "p", "blockquote", "dt", "dd", "figcaption", "caption", "summary", "legend",
          "th", "td" -> {
        addParagraph(blocks, inlineText(element));
        collectBlockChildren(element, blocks);
      }
      default -> collect(element, blocks);
    }
  }

  private static void collectListItem(Element item, List<Block> blocks) {
    String text = inlineText(item);
    if (!text.isBlank()) {
      addParagraph(blocks, LIST_ITEM_PREFIX + text);
    }
    collectBlockChildren(item, blocks);
  }

  private static void collectBlockChildren(Element parent, List<Block> blocks) {
    for (Node child : parent.childNodes()) {
      if (child instanceof Element element && isBlockElement(element)) {
        collectElement(element, blocks);
      }
    }
  }

  private static String inlineText(Element element) {
    StringBuilder out = new StringBuilder();
    appendInline(element, out);
    return clean(out.toString());
  }

  private static void appendInline(Element element, StringBuilder out) {
    for (Node child : element.childNodes()) {
      if (child instanceof TextNode text) {
        out.append(text.text());
      } else if (child instanceof Element nested) {
        if ("br".equals(nested.normalName()) || isBlockElement(nested)) {
          out.append(' ');
        } else {
          appendInline(nested, out);
        }
      }
    }
  }

  private static String tableRow(Element row) {
    List<String> cells = new ArrayList<>();
    for (Element cell : row.children()) {
      String tag = cell.normalName();
      if ("th".equals(tag) || "td".equals(tag)) {
        cells.add(cellText(cell));
      }
    }
    if (cells.isEmpty()) {
      return clean(row.text());
    }
    boolean hasText = false;
    for (String cell : cells) {
      hasText = hasText || !cell.isBlank();
    }
    return hasText ? String.join(CELL_SEPARATOR, cells) : "";
  }

  private static String cellText(Element cell) {
    List<Block> blocks = new ArrayList<>();
    collect(cell, blocks);
    return join(blocks);
  }

  private static void flushInline(List<Block> blocks, StringBuilder inline) {
    addParagraph(blocks, clean(inline.toString()));
    inline.setLength(0);
  }

  private static void addHeading(List<Block> blocks, int level, String text) {
    if (!text.isBlank()) {
      blocks.add(new Block(level, text));
    }
  }

  private static void addParagraph(List<Block> blocks, String text) {
    if (!text.isBlank()) {
      blocks.add(new Block(NOT_A_HEADING, text));
    }
  }

  private static void append(StringBuilder out, String text) {
    if (text.isBlank()) {
      return;
    }
    if (!out.isEmpty()) {
      out.append("\n\n");
    }
    out.append(text);
  }

  private static String removeInvisibles(String text) {
    return ZERO_WIDTH.matcher(text).replaceAll("");
  }

  private static boolean isBlockElement(Element element) {
    return BLOCK_TAGS.contains(element.normalName());
  }

  private static boolean isHeading(String tag) {
    return tag.length() == HEADING_TAG_LENGTH && tag.charAt(0) == HEADING_PREFIX
        && tag.charAt(1) >= MIN_HEADING_DIGIT && tag.charAt(1) <= MAX_HEADING_DIGIT;
  }

  private static int headingLevel(String tag) {
    int level = tag.charAt(1) - '0';
    return Math.max(MIN_HEADING_LEVEL, Math.min(MAX_HEADING_LEVEL, level));
  }

  private static boolean isAriaHidden(Element element) {
    return ARIA_HIDDEN_TRUE.equalsIgnoreCase(element.attr("aria-hidden").strip());
  }

  private static boolean isStyleHidden(Element element) {
    String compact = element.attr("style").toLowerCase(Locale.ROOT).replaceAll("\\s+", "");
    return INVISIBLE_STYLE.matcher(compact).find();
  }

  /** Bloque de texto en orden de documento.
   * @param headingLevel 1..6 si es encabezado, 0 si es párrafo
   * @param text texto ya normalizado */
  record Block(int headingLevel, String text) {

    /** @return {@code true} si el bloque abre una sección */
    boolean isHeading() {
      return headingLevel > NOT_A_HEADING;
    }
  }
}
