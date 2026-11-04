package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.util.ArrayList;
import java.util.List;

/**
 * Utilitario para detectar y partir bloques tabulares propagando
 * las cabeceras (SDD 11).
 */
final class TableSplitter {

  /** Cantidad mínima de líneas para considerar un bloque como tabla. */
  private static final int MIN_TABLE_LINES = 2;

  private TableSplitter() { }

  /**
   * @param text texto del bloque tabular
   * @param targetSize tamaño objetivo de fragmento
   * @return fragmentos tabulares con cabecera propagada
   */
  static List<String> splitTableGroup(String text, int targetSize) {
    String[] lines = text.split("\n", -1);
    List<String> nonBlankLines = new ArrayList<>();
    for (String line : lines) {
      if (!line.isBlank()) {
        nonBlankLines.add(line.strip());
      }
    }
    if (nonBlankLines.isEmpty()) {
      return List.of();
    }
    if (text.length() <= targetSize) {
      return List.of(text.trim());
    }
    String header = nonBlankLines.get(0);
    int dataStartIndex = 1;
    if (nonBlankLines.size() > 1 && nonBlankLines.get(1).contains("---")) {
      header = header + '\n' + nonBlankLines.get(1);
      dataStartIndex = 2;
    }
    List<String> chunks = new ArrayList<>();
    StringBuilder currentChunk = new StringBuilder(header);
    for (int i = dataStartIndex; i < nonBlankLines.size(); i++) {
      String row = nonBlankLines.get(i);
      if (currentChunk.length() + 1 + row.length() > targetSize
          && currentChunk.length() > header.length()) {
        chunks.add(currentChunk.toString().trim());
        currentChunk.setLength(0);
        currentChunk.append(header);
      }
      currentChunk.append('\n').append(row);
    }
    if (currentChunk.length() > header.length()) {
      chunks.add(currentChunk.toString().trim());
    }
    if (chunks.isEmpty()) {
      return List.of(header.trim());
    }
    return chunks;
  }

  /**
   * @param block texto a evaluar
   * @return {@code true} si tiene estructura de tabla
   */
  static boolean isTable(String block) {
    if (isTableBlock(block)) {
      return true;
    }
    String[] lines = block.split("\n", -1);
    if (lines.length >= MIN_TABLE_LINES) {
      int pipeLines = 0;
      for (String line : lines) {
        String stripped = line.strip();
        if (stripped.startsWith("|") && stripped.endsWith("|")) {
          pipeLines++;
        }
      }
      if (pipeLines >= MIN_TABLE_LINES && pipeLines >= lines.length - 1) {
        return true;
      }
    }
    return false;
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
}
