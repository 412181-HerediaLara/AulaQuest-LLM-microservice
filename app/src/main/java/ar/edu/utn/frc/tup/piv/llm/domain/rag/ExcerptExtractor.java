package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.util.List;

/** Elige el fragmento útil de una cita RAG (SDD 09, D1-D3). Puro, sin Spring:
 * descarta el encabezado de fuente, puntúa la prosa, colapsa las tablas y corta
 * en límite de oración. */
public final class ExcerptExtractor {

  private ExcerptExtractor() { }

  /** @param content contenido del chunk
   * @param maxChars tope del extracto
   * @return el extracto, sin metadatos ni relleno de tabla */
  public static String extract(String content, int maxChars) {
    return extract(content, maxChars, null).text();
  }

  /** @param content contenido del chunk
   * @param maxChars tope del extracto
   * @param query consulta del alumno, para preferir los bloques que la cubren
   * @return el extracto elegido y si tenía prosa */
  public static Excerpt extract(String content, int maxChars, String query) {
    if (content == null || content.isBlank() || maxChars <= 0) {
      return new Excerpt("", false);
    }
    String cleaned = ExcerptBlocks.withoutSourceHeader(content);
    List<ExcerptBlocks.Block> classified = ExcerptBlocks.classify(cleaned);
    ExcerptBlocks.Block winner =
        ExcerptBlocks.bestProse(classified, ExcerptBlocks.words(query));
    if (winner != null) {
      return new Excerpt(ExcerptBlocks.fit(winner, classified, maxChars), true);
    }
    ExcerptBlocks.Block table = ExcerptBlocks.firstTable(classified);
    if (table != null) {
      String tableText = ExcerptTables.tableExcerpt(table.raw(), maxChars);
      if (!tableText.isBlank()) {
        return new Excerpt(tableText, false);
      }
      // Una tabla sin caption ni celdas legibles no aporta extracto: devolver
      // sus pipes crudos haría que la cita empiece con basura.
      return new Excerpt("", false);
    }
    String fallback = classified.isEmpty() ? cleaned : classified.get(0).raw();
    return new Excerpt(ExcerptCuts.cutWords(fallback, maxChars), false);
  }

  /** Resultado de la extracción.
   * @param text extracto listo para publicar
   * @param prose {@code true} si se encontró prosa; {@code false} si solo había
   *     tabla o diagrama */
  public record Excerpt(String text, boolean prose) { }
}
