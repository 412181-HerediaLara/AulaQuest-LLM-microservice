package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.util.ArrayList;
import java.util.List;

/** Colapsa una tabla a caption y primeras filas para el extracto (SDD 09, D2). */
final class ExcerptTables {

  /** Filas de datos que se conservan al colapsar. */
  private static final int MAX_TABLE_ROWS = 3;

  /** Separador de las celdas y filas colapsadas. */
  static final String COLLAPSED_SEPARATOR = " · ";

  private ExcerptTables() { }

  /** @param text texto que empieza con una tabla
   * @param maxChars tope
   * @return caption + encabezado + hasta tres filas, sin pipes */
  static String tableExcerpt(String text, int maxChars) {
    List<String> lines = new ArrayList<>();
    for (String line : text.split("\n", -1)) {
      String stripped = line.strip();
      if (!stripped.isEmpty()) {
        lines.add(stripped);
      }
    }
    String caption = lines.stream()
        .filter(l -> !isTableRow(l) && !isSeparatorRow(l) && containsLetter(l))
        .findFirst()
        .orElse("");
    List<String> rows = lines.stream().filter(ExcerptTables::isTableRow).toList();
    List<String> collapsed = new ArrayList<>();
    if (!caption.isEmpty()) {
      collapsed.add(caption);
    }
    int from = 0;
    while (from < rows.size() && isSeparatorRow(rows.get(from))) {
      from++;
    }
    int added = 0;
    for (int i = from; i < rows.size() && added < MAX_TABLE_ROWS + 1; i++) {
      String row = collapseRow(rows.get(i));
      if (!row.isEmpty()) {
        collapsed.add(row);
        added++;
      }
    }
    String joined = String.join(COLLAPSED_SEPARATOR, collapsed);
    return joined.length() <= maxChars ? joined : cutTable(joined, maxChars);
  }

  private static boolean isTableRow(String line) {
    return line.indexOf('|') >= 0 && ExcerptBlocks.tableRatio(line) >= ExcerptBlocks.TABLE_RATIO;
  }

  private static boolean containsLetter(String text) {
    for (int i = 0; i < text.length(); i++) {
      if (Character.isLetter(text.charAt(i))) {
        return true;
      }
    }
    return false;
  }

  private static boolean isSeparatorRow(String line) {
    return line.replace("|", "").replace("-", "").replace("+", "").replace(":", "").isBlank();
  }

  private static String collapseRow(String row) {
    List<String> cells = new ArrayList<>();
    for (String cell : row.split("\\|", -1)) {
      String trimmed = cell.strip();
      if (!trimmed.isEmpty() && !trimmed.matches("[-:+\\s]+")) {
        cells.add(trimmed);
      }
    }
    return String.join(COLLAPSED_SEPARATOR, cells);
  }

  private static String cutTable(String text, int maxChars) {
    String window = text.substring(0, ExcerptCuts.safeEnd(text, maxChars));
    int boundary = window.lastIndexOf(COLLAPSED_SEPARATOR);
    return boundary > 0
        ? window.substring(0, boundary).strip()
        : ExcerptCuts.cutWords(text, maxChars);
  }
}
