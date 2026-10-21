package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.util.UUID;

/** Ubicación de un material dentro de la estructura de unidades de un curso (HU 11990).
 * Transporta la sección donde está el material, la sección de primer nivel (unidad)
 * y el orden de esa unidad, tal como los publica Cursos en el evento de material.
 *
 * <p>Ningún componente de Spring: pertenece al dominio puro.
 *
 * @param courseSectionId sección de Cursos donde está el material (unidad o sub-unidad)
 * @param unitSectionId   sección de primer nivel (la propia o la de la unidad padre)
 * @param unitOrder       {@code order_index} de la unidad; debe ser {@code null} o {@code >= 0} */
public record MaterialPlacement(UUID courseSectionId, UUID unitSectionId, Integer unitOrder) {

  /** Constructor compacto: rechaza {@code unitOrder} negativo.
   *
   * @throws IllegalArgumentException si {@code unitOrder} no es {@code null} y es {@code < 0} */
  public MaterialPlacement {
    if (unitOrder != null && unitOrder < 0) {
      throw new IllegalArgumentException(
          "unitOrder debe ser null o >= 0, pero fue: " + unitOrder);
    }
  }

  /** Fábrica que devuelve {@code null} cuando los tres argumentos son {@code null}, evitando
   * construir un placement vacío que solo añadiría ruido a los registros y a los tests.
   *
   * @param courseSectionId sección de Cursos donde está el material
   * @param unitSectionId   sección de primer nivel de la unidad
   * @param unitOrder       {@code order_index} de la unidad; {@code null} o {@code >= 0}
   * @return un {@link MaterialPlacement} con los valores dados, o {@code null} si los tres son
   *     {@code null} */
  public static MaterialPlacement ofNullable(
      UUID courseSectionId, UUID unitSectionId, Integer unitOrder) {
    if (courseSectionId == null && unitSectionId == null && unitOrder == null) {
      return null;
    }
    return new MaterialPlacement(courseSectionId, unitSectionId, unitOrder);
  }
}
