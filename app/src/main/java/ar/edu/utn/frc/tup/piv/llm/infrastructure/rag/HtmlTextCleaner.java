package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.InvalidDocumentSourceException;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Locale;
import java.util.regex.Pattern;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

/** Limpieza y localización del contenido principal de un DOM HTML. No ejecuta
 * scripts ni resuelve recursos; el ocultamiento por estilos solo se filtra de
 * forma inline y best-effort. */
final class HtmlTextCleaner {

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

  /** Constructor privado: la clase solo expone comportamiento estático. */
  private HtmlTextCleaner() {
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
        .filter(HtmlTextCleaner::isAriaHidden)
        .forEach(Element::remove);
    document.select(STYLE_SELECTOR).stream()
        .filter(HtmlTextCleaner::isStyleHidden)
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

  /** @param raw texto crudo de un bloque preformateado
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

  private static String removeInvisibles(String text) {
    return ZERO_WIDTH.matcher(text).replaceAll("");
  }

  private static boolean isAriaHidden(Element element) {
    return ARIA_HIDDEN_TRUE.equalsIgnoreCase(element.attr("aria-hidden").strip());
  }

  private static boolean isStyleHidden(Element element) {
    String compact = element.attr("style").toLowerCase(Locale.ROOT).replaceAll("\\s+", "");
    return INVISIBLE_STYLE.matcher(compact).find();
  }
}
