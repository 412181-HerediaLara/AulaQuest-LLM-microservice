package ar.edu.utn.frc.tup.piv.llm.moderation.application.dto;

import java.util.List;

/** @param <T> tipo de los elementos de la página
 * @param content elementos de la página actual
 * @param page número de página (base 0)
 * @param size tamaño de página solicitado
 * @param totalElements cantidad total de elementos en todas las páginas
 * @param totalPages cantidad total de páginas */
public record PagedResult<T>(
    List<T> content, int page, int size, long totalElements, int totalPages) {
  /** @param <T> tipo de los elementos de la página
   * @param content elementos de la página actual, o {@code null}
   * @param page número de página (base 0)
   * @param size tamaño de página solicitado
   * @param totalElements cantidad total de elementos en todas las páginas
   * @return la página construida */
  public static <T> PagedResult<T> of(List<T> content, int page, int size, long totalElements) {
    int totalPages = size > 0 ? (int) Math.ceil((double) totalElements / size) : 0;
    return new PagedResult<>(
        content != null ? content : List.of(), page, size, totalElements, totalPages);
  }
}
