package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.util.List;

/** Una página de uso por alumno.
 * @param items alumnos de la página
 * @param hasMore si hay una página siguiente
 * @param totalItems alumnos con uso en todo el período, no solo en la página */
public record StudentUsagePage(List<StudentUsage> items, boolean hasMore, long totalItems) {
  /** Copia defensiva. */
  public StudentUsagePage {
    items = List.copyOf(items);
  }
}
