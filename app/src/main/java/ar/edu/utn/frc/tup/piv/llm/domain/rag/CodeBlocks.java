package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Quita del texto los bloques de código cercados para que no se indexen como
 * evidencia RAG. Los bloques Mermaid se conservan: son la estructura textual de
 * un diagrama y forman parte de su cita. */
public final class CodeBlocks {

  /** Lenguaje cuyo contenido no es código de programa sino un diagrama. */
  private static final String MERMAID = "mermaid";

  /** Cantidad mínima de caracteres de un delimitador de bloque. */
  private static final int MIN_FENCE_LENGTH = 3;

  private CodeBlocks() { }

  /** @param text texto de una página o fragmento
   * @return el texto sin bloques de código cercados, conservando los Mermaid */
  public static String withoutCode(String text) {
    if (text == null || text.isBlank()) {
      return text;
    }
    String[] lines = text.split("\n", -1);
    List<String> kept = new ArrayList<>(lines.length);
    boolean removed = false;
    int index = 0;
    while (index < lines.length) {
      Fence opening = Fence.at(lines[index]);
      if (opening == null) {
        kept.add(lines[index]);
        index++;
        continue;
      }
      int closing = closingIndex(lines, index + 1, opening);
      if (opening.mermaid()) {
        for (int i = index; i <= closing; i++) {
          kept.add(lines[i]);
        }
      } else {
        removed = true;
      }
      index = closing + 1;
    }
    return removed ? normalize(kept) : text;
  }

  private static int closingIndex(String[] lines, int from, Fence opening) {
    for (int i = from; i < lines.length; i++) {
      Fence candidate = Fence.at(lines[i]);
      if (candidate != null && candidate.marker() == opening.marker()
          && candidate.length() >= opening.length() && candidate.info().isEmpty()) {
        return i;
      }
    }
    return lines.length - 1;
  }

  private static String normalize(List<String> lines) {
    String joined = String.join("\n", lines).replaceAll("\n{3,}", "\n\n");
    return joined.strip();
  }

  /** Línea que abre o cierra un bloque cercado.
   * @param marker carácter del delimitador
   * @param length cantidad de delimitadores
   * @param info lenguaje declarado, en minúsculas */
  private record Fence(char marker, int length, String info) {

    static Fence at(String line) {
      String stripped = line.stripLeading();
      if (stripped.isEmpty() || (stripped.charAt(0) != '`' && stripped.charAt(0) != '~')) {
        return null;
      }
      char marker = stripped.charAt(0);
      int length = 0;
      while (length < stripped.length() && stripped.charAt(length) == marker) {
        length++;
      }
      if (length < MIN_FENCE_LENGTH) {
        return null;
      }
      String info = stripped.substring(length).strip().toLowerCase(Locale.ROOT);
      return new Fence(marker, length, info);
    }

    boolean mermaid() {
      return MERMAID.equals(info) || info.startsWith(MERMAID + " ");
    }
  }
}
