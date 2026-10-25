package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import java.util.ArrayList;
import java.util.List;
import org.jsoup.nodes.Element;

/** Convierte una fila HTML en una línea con sus celdas separadas, conservando
 * el contenido de bloques internos como listas y preformateados. */
final class HtmlTableRenderer {

  /** Separador entre las celdas de una fila de tabla. */
  private static final String CELL_SEPARATOR = " | ";

  /** Constructor privado: la clase solo expone comportamiento estático. */
  private HtmlTableRenderer() {
  }

  /** @param row fila de tabla
   * @return el texto de la fila con sus celdas separadas */
  static String row(Element row) {
    List<String> cells = new ArrayList<>();
    for (Element cell : row.children()) {
      String tag = cell.normalName();
      if ("th".equals(tag) || "td".equals(tag)) {
        cells.add(cellText(cell));
      }
    }
    if (cells.isEmpty()) {
      return HtmlTextCleaner.clean(row.text());
    }
    boolean hasText = false;
    for (String cell : cells) {
      hasText = hasText || !cell.isBlank();
    }
    return hasText ? String.join(CELL_SEPARATOR, cells) : "";
  }

  private static String cellText(Element cell) {
    return HtmlTextExtractor.join(HtmlBlockCollector.collect(cell));
  }
}
