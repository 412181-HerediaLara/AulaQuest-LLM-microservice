package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.util.ArrayList;
import java.util.List;

/** Parte el texto de una página en piezas sin mezclar tabla y prosa (SDD 09,
 * D6) y respetando fronteras naturales. */
final class TextSplitter {

  /** Distancia mínima para aceptar un límite de párrafo u oración. */
  private static final int MIN_BOUNDARY_DISTANCE_STRONG = 150;

  /** Distancia mínima para aceptar un salto de línea. */
  private static final int MIN_BOUNDARY_DISTANCE_LINE = 100;

  /** Distancia mínima para aceptar un espacio. */
  private static final int MIN_BOUNDARY_DISTANCE_SPACE = 50;

  private TextSplitter() { }

  /** @param text texto de la página
   * @param targetSize tamaño objetivo
   * @param overlap solapamiento
   * @return las piezas de la página */
  static List<String> splitPage(String text, int targetSize, int overlap) {
    String[] blocks = text.split("\\n\\s*\\n", -1);
    List<String> pieces = new ArrayList<>();
    StringBuilder group = new StringBuilder();
    Boolean groupIsTable = null;
    for (String block : blocks) {
      if (block.isBlank()) {
        continue;
      }
      boolean table = isTableBlock(block);
      if (groupIsTable != null && groupIsTable != table) {
        pieces.addAll(splitIntoPieces(group.toString(), targetSize, overlap));
        group.setLength(0);
      }
      if (!group.isEmpty()) {
        group.append("\n\n");
      }
      group.append(block);
      groupIsTable = table;
    }
    if (!group.isEmpty()) {
      pieces.addAll(splitIntoPieces(group.toString(), targetSize, overlap));
    }
    return pieces;
  }

  private static boolean isTableBlock(String block) {
    int significant = 0;
    int table = 0;
    for (int i = 0; i < block.length(); i++) {
      char c = block.charAt(i);
      if (Character.isLetterOrDigit(c)) {
        significant++;
      } else if (!Character.isWhitespace(c)) {
        table++;
      }
    }
    int total = significant + table;
    return total > 0 && (double) table / total >= ChunkSanitizer.TABLE_RATIO;
  }

  private static List<String> splitIntoPieces(String text, int targetSize, int overlap) {
    List<String> pieces = new ArrayList<>();
    int textLength = text.length();
    if (textLength <= targetSize) {
      pieces.add(text.trim());
      return pieces;
    }
    int start = 0;
    while (start < textLength) {
      int end = Math.min(start + targetSize, textLength);
      if (end < textLength) {
        int naturalBoundary = findNaturalBoundary(text, start, end);
        if (naturalBoundary > start + (targetSize / 2)) {
          end = Math.min(naturalBoundary, end);
        }
      }
      String chunkContent = text.substring(start, end).trim();
      if (!chunkContent.isEmpty()) {
        pieces.add(chunkContent);
      }
      if (end >= textLength) {
        break;
      }
      start = Math.max(end - overlap, start + 1);
    }
    return pieces;
  }

  private static int findNaturalBoundary(String text, int start, int end) {
    int paragraphBreak = text.lastIndexOf("\n\n", end);
    if (paragraphBreak > start + MIN_BOUNDARY_DISTANCE_STRONG) {
      return paragraphBreak + 2;
    }
    int sentenceEnd = text.lastIndexOf(". ", end);
    if (sentenceEnd > start + MIN_BOUNDARY_DISTANCE_STRONG) {
      return sentenceEnd + 2;
    }
    int questionEnd = text.lastIndexOf("? ", end);
    if (questionEnd > start + MIN_BOUNDARY_DISTANCE_STRONG) {
      return questionEnd + 2;
    }
    int exclamationEnd = text.lastIndexOf("! ", end);
    if (exclamationEnd > start + MIN_BOUNDARY_DISTANCE_STRONG) {
      return exclamationEnd + 2;
    }
    int lineBreak = text.lastIndexOf('\n', end);
    if (lineBreak > start + MIN_BOUNDARY_DISTANCE_LINE) {
      return lineBreak + 1;
    }
    int space = text.lastIndexOf(' ', end);
    if (space > start + MIN_BOUNDARY_DISTANCE_SPACE) {
      return space + 1;
    }
    return end;
  }
}
