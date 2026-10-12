package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.consumption;

import com.fasterxml.jackson.annotation.JsonProperty;

/** Posicion de la pagina dentro del resultado.
 * @param number numero de pagina, desde cero
 * @param size filas pedidas por pagina
 * @param totalItems total de filas de la consulta
 * @param totalPages cantidad de paginas */
public record PageInfo(
    int number,
    int size,
    @JsonProperty("total_items") long totalItems,
    @JsonProperty("total_pages") long totalPages) {

  /** @param number numero de pagina, desde cero
   * @param size filas pedidas por pagina
   * @param totalItems total de filas de la consulta
   * @return la posicion, con las paginas redondeadas hacia arriba */
  public static PageInfo of(int number, int size, long totalItems) {
    return new PageInfo(number, size, totalItems, (totalItems + size - 1) / size);
  }
}
