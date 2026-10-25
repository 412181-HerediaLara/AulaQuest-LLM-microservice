package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import java.util.List;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

/** Punto de entrada del texto HTML: limpia el DOM, localiza el contenedor
 * principal y devuelve sus bloques o el texto completo. No ejecuta scripts ni
 * resuelve recursos. */
final class HtmlTextExtractor {

  /** Constructor privado: la clase solo expone comportamiento estático. */
  private HtmlTextExtractor() {
  }

  /** @param container contenedor principal
   * @return bloques de texto y encabezados en orden */
  static List<Block> blocks(Element container) {
    return HtmlBlockCollector.collect(container);
  }

  /** @param document DOM original
   * @return el texto principal completo, sin secciones */
  static String mainText(Document document) {
    HtmlTextCleaner.stripNoise(document);
    return join(blocks(HtmlTextCleaner.mainContainer(document)));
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

  private static void append(StringBuilder out, String text) {
    if (text.isBlank()) {
      return;
    }
    if (!out.isEmpty()) {
      out.append("\n\n");
    }
    out.append(text);
  }

  /** Bloque de texto en orden de documento.
   * @param headingLevel 1..6 si es encabezado, 0 si es párrafo
   * @param text texto ya normalizado */
  record Block(int headingLevel, String text) {

    /** @return {@code true} si el bloque abre una sección */
    boolean isHeading() {
      return headingLevel > HtmlDomRules.NOT_A_HEADING;
    }
  }
}
