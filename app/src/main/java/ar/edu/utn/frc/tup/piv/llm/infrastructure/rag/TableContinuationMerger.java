package ar.edu.utn.frc.tup.piv.llm.infrastructure.rag;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.ExtractedTable;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/** Agrupa en una sola tabla las continuaciones de la página siguiente que
 * repiten el mismo encabezado, y descarta el encabezado duplicado (auditoría
 * EP-09, T06). Así un cuadro que cruza páginas genera fragmentos proporcionales
 * a su contenido real, en vez de uno por página con su encabezado repetido. */
final class TableContinuationMerger {

  private TableContinuationMerger() { }

  /** @param tables tablas extraídas, en orden de página
   * @param markdown generador del markdown a partir de las filas
   * @return las tablas agrupadas, sin encabezados repetidos */
  static List<ExtractedTable> merge(
      List<ExtractedTable> tables, Function<List<List<String>>, String> markdown) {
    List<ExtractedTable> merged = new ArrayList<>();
    int lastPage = Integer.MIN_VALUE;
    for (ExtractedTable table : tables) {
      ExtractedTable previous = merged.isEmpty() ? null : merged.get(merged.size() - 1);
      if (previous != null && table.pageNumber() == lastPage + 1 && continues(previous, table)) {
        merged.set(merged.size() - 1, join(previous, table, markdown));
      } else {
        merged.add(table);
      }
      lastPage = table.pageNumber();
    }
    return merged;
  }

  /** @param previous tabla ya acumulada
   * @param next tabla de la página siguiente
   * @param markdown generador del markdown
   * @return la tabla agrupada, sin el encabezado repetido de {@code next} */
  private static ExtractedTable join(
      ExtractedTable previous, ExtractedTable next, Function<List<List<String>>, String> markdown) {
    List<List<String>> rows = new ArrayList<>(previous.rows());
    rows.addAll(next.rows().subList(1, next.rows().size()));
    return new ExtractedTable(previous.pageNumber(), rows, markdown.apply(rows));
  }

  /** @param previous tabla ya acumulada
   * @param next tabla de la página siguiente
   * @return {@code true} si {@code next} continúa a {@code previous}: mismo
   *     número de columnas y mismo encabezado (primera fila) */
  private static boolean continues(ExtractedTable previous, ExtractedTable next) {
    return next.columnCount() == previous.columnCount()
        && next.rows().get(0).equals(previous.rows().get(0));
  }
}
