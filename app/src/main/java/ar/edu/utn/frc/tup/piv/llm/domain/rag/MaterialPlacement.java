package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.util.UUID;

/** Ubicación de material en la estructura de unidades (HU 11990).
 * @param courseSectionId sección donde está el material
 * @param unitSectionId sección de primer nivel (unidad)
 * @param unitOrder orden de la unidad, o {@code null} */
public record MaterialPlacement(UUID courseSectionId, UUID unitSectionId, Integer unitOrder) {

  /** Constructor compacto: rechaza {@code unitOrder} negativo.
   * @throws IllegalArgumentException si {@code unitOrder} es {@code < 0} */
  public MaterialPlacement {
    if (unitOrder != null && unitOrder < 0) {
      throw new IllegalArgumentException(
          "unitOrder debe ser null o >= 0, pero fue: " + unitOrder);
    }
  }

  /** Fábrica que devuelve {@code null} si los tres argumentos son nulos.
   * @param courseSectionId sección donde está el material
   * @param unitSectionId sección de primer nivel
   * @param unitOrder orden de unidad, o {@code null}
   * @return placement creado, o {@code null} si todos son nulos */
  public static MaterialPlacement ofNullable(
      UUID courseSectionId, UUID unitSectionId, Integer unitOrder) {
    if (courseSectionId == null && unitSectionId == null && unitOrder == null) {
      return null;
    }
    return new MaterialPlacement(courseSectionId, unitSectionId, unitOrder);
  }
}
