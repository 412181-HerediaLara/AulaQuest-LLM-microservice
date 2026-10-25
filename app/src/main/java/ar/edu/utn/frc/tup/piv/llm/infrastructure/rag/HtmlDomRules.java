package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import java.util.Set;
import org.jsoup.nodes.Element;

/** Reglas estructurales del DOM HTML compartidas por el extractor de bloques.
 * No ejecuta scripts ni resuelve recursos. */
final class HtmlDomRules {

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
  static final int NOT_A_HEADING = 0;

  /** Constructor privado: la clase solo expone reglas estáticas. */
  private HtmlDomRules() {
  }

  /** @param element elemento del DOM
   * @return {@code true} si delimita un bloque */
  static boolean isBlockElement(Element element) {
    return BLOCK_TAGS.contains(element.normalName());
  }

  /** @param tag nombre normalizado de la etiqueta
   * @return {@code true} si es un encabezado h1..h6 */
  static boolean isHeading(String tag) {
    return tag.length() == HEADING_TAG_LENGTH && tag.charAt(0) == HEADING_PREFIX
        && tag.charAt(1) >= MIN_HEADING_DIGIT && tag.charAt(1) <= MAX_HEADING_DIGIT;
  }

  /** @param tag etiqueta de encabezado ya validada
   * @return su nivel entre 1 y 6 */
  static int headingLevel(String tag) {
    int level = tag.charAt(1) - '0';
    return Math.max(MIN_HEADING_LEVEL, Math.min(MAX_HEADING_LEVEL, level));
  }
}
