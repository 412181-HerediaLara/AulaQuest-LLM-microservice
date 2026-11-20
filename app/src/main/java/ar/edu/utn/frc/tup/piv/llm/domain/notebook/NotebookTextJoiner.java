package ar.edu.utn.frc.tup.piv.llm.domain.notebook;

import java.util.ArrayList;
import java.util.List;

/** Arma el texto de cada página con sus fragmentos, sin repetir el tramo que
 * dos fragmentos seguidos comparten por el solapamiento con que se partió.
 * Límite: si ese tramo mide menos de {@link #MIN_OVERLAP} o más que el
 * solapamiento configurado hoy (la fuente se leyó con otro), se deja repetido
 * y los fragmentos se unen con un salto de línea: el texto sigue legible. */
public final class NotebookTextJoiner {
  /** Coincidencia mínima para tomarla como solapamiento, no casualidad. */
  static final int MIN_OVERLAP = 20;

  private NotebookTextJoiner() { }

  /** @param fragments fragmentos en orden de página y de índice
   * @param maxOverlap solapamiento con que se partió, en caracteres
   * @return una entrada por página, en el mismo orden */
  public static List<NotebookPageText> join(List<NotebookPageText> fragments, int maxOverlap) {
    List<NotebookPageText> pages = new ArrayList<>();
    StringBuilder text = new StringBuilder();
    boolean started = false;
    int page = 0;
    for (NotebookPageText fragment : fragments) {
      if (started && fragment.pageNumber() == page) {
        append(text, fragment.text(), maxOverlap);
        continue;
      }
      if (started) {
        pages.add(new NotebookPageText(page, text.toString()));
      }
      started = true;
      page = fragment.pageNumber();
      text.setLength(0);
      text.append(fragment.text());
    }
    if (started) {
      pages.add(new NotebookPageText(page, text.toString()));
    }
    return pages;
  }

  private static void append(StringBuilder text, String next, int maxOverlap) {
    int shared = overlap(text, next, maxOverlap);
    if (shared > 0) {
      text.append(next, shared, next.length());
    } else {
      text.append('\n').append(next);
    }
  }

  /** @param previous texto ya armado
   * @param next fragmento siguiente
   * @param maxOverlap largo máximo a buscar: en un texto que se repite, el
   *     mayor solapamiento posible puede ser más largo que el real
   * @return el largo del mayor final de previous con que empieza next, o 0 */
  static int overlap(CharSequence previous, String next, int maxOverlap) {
    int longest = Math.min(maxOverlap, Math.min(previous.length(), next.length()));
    for (int length = longest; length >= MIN_OVERLAP; length--) {
      if (endsWith(previous, next, length)) {
        return length;
      }
    }
    return 0;
  }

  private static boolean endsWith(CharSequence previous, String next, int length) {
    int offset = previous.length() - length;
    for (int i = 0; i < length; i++) {
      if (previous.charAt(offset + i) != next.charAt(i)) {
        return false;
      }
    }
    return true;
  }
}
