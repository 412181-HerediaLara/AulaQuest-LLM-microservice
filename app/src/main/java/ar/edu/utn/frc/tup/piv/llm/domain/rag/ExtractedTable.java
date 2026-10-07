package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.util.List;

/** Tabla extraída de una página del material (HU #3989, tarea 3993): filas y
 * columnas preservadas, más una representación Markdown lista para indexar.
 * @param pageNumber página de origen, 1-based
 * @param rows celdas de la tabla, fila por fila
 * @param markdown representación Markdown de la tabla */
public record ExtractedTable(int pageNumber, List<List<String>> rows, String markdown) {

  /** Validación defensiva: página, filas y markdown son obligatorios. */
  public ExtractedTable {
    if (pageNumber <= 0) {
      throw new IllegalArgumentException("pageNumber debe ser >= 1");
    }
    if (rows == null || rows.isEmpty()) {
      throw new IllegalArgumentException("La tabla debe tener al menos una fila");
    }
    if (markdown == null) {
      throw new IllegalArgumentException("markdown es obligatorio");
    }
    rows = rows.stream().map(fila -> List.copyOf(fila)).toList();
  }

  /** @return la cantidad de columnas de la primera fila */
  public int columnCount() {
    return rows.get(0).size();
  }
}
