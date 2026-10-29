package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Aísla la responsabilidad de descartar fragmentos basura. Sin estado: cada
 * llamada recibe el tamaño mínimo que debe cumplir el fragmento. También
 * descarta las tablas y figuras que no tienen prosa suficiente para citarse
 * (SDD 09, D6; SDD 10, D11). */
public record ChunkSanitizer() {
  /** Proporción de símbolos no alfanuméricos que identifica una tabla. */
  public static final double TABLE_RATIO = 0.30;

  /** Caracteres de prosa que debe tener una tabla para conservarse. */
  public static final int MIN_TABLE_PROSE_CHARS = 200;

  /** Caracteres mínimos de texto descriptivo para conservar una figura. */
  public static final int MIN_FIGURE_PROSE_CHARS = 80;

  /** Filtra los fragmentos que no cumplen con la longitud mínima o son puro ruido.
   * @param chunks lista original de fragmentos
   * @param minSize tamaño mínimo aceptable
   * @return nueva lista de fragmentos válidos */
  public List<DocumentChunk> sanitize(List<DocumentChunk> chunks, int minSize) {
    return sanitizeDetailed(chunks, minSize).chunks();
  }

  /** Igual que {@link #sanitize(List, int)}, informando cuántos fragmentos se
   * descartaron por ser tabla sin prosa.
   * @param chunks lista original de fragmentos
   * @param minSize tamaño mínimo aceptable
   * @return los fragmentos válidos y el descarte por {@code TABLA_SIN_PROSA} */
  public Sanitization sanitizeDetailed(List<DocumentChunk> chunks, int minSize) {
    if (chunks == null) {
      return new Sanitization(List.of(), 0);
    }
    List<DocumentChunk> valid = new ArrayList<>(chunks.size());
    int discardedTables = 0;
    for (DocumentChunk chunk : chunks) {
      String cleaned = CodeBlocks.withoutCode(chunk.contentText());
      if (cleaned == null || cleaned.isBlank() || cleaned.length() < minSize) {
        continue;
      }
      if (isTableWithoutProse(cleaned)) {
        discardedTables++;
        continue;
      }
      if (isFigureWithoutText(chunk, cleaned)) {
        continue;
      }
      valid.add(cleaned.equals(chunk.contentText()) ? chunk : chunk.conContenido(cleaned));
    }
    return new Sanitization(List.copyOf(valid), discardedTables);
  }

  /** @param chunk fragmento candidato
   * @param content contenido textual limpio
   * @return {@code true} si es figura sin descripción sustantiva */
  static boolean isFigureWithoutText(DocumentChunk chunk, String content) {
    if (chunk == null || chunk.pageType() == null) {
      return false;
    }
    String pageType = chunk.pageType().trim().toUpperCase(Locale.ROOT);
    return "FIGURE".equals(pageType)
        && (content == null || content.strip().length() < MIN_FIGURE_PROSE_CHARS);
  }

  /** @param content texto del fragmento
   * @return {@code true} si domina la tabla y no alcanza la prosa mínima */
  static boolean isTableWithoutProse(String content) {
    int significant = 0;
    int table = 0;
    int proseChars = 0;
    for (String line : content.split("\n", -1)) {
      String stripped = line.strip();
      if (stripped.isEmpty()) {
        continue;
      }
      int lineTable = 0;
      int lineSignificant = 0;
      for (int i = 0; i < stripped.length(); i++) {
        char c = stripped.charAt(i);
        if (Character.isLetterOrDigit(c)) {
          lineSignificant++;
        } else if (!Character.isWhitespace(c)) {
          lineTable++;
        }
      }
      significant += lineSignificant;
      table += lineTable;
      int lineTotal = lineSignificant + lineTable;
      if (lineTotal > 0 && (double) lineTable / lineTotal < TABLE_RATIO) {
        proseChars += lineSignificant;
      }
    }
    int total = significant + table;
    boolean tableDominant = total > 0 && (double) table / total >= TABLE_RATIO;
    return tableDominant && proseChars < MIN_TABLE_PROSE_CHARS;
  }

  /** Resultado del saneado.
   * @param chunks fragmentos conservados
   * @param discardedTableWithoutProse fragmentos descartados por tabla sin prosa */
  public record Sanitization(List<DocumentChunk> chunks, int discardedTableWithoutProse) { }
}
