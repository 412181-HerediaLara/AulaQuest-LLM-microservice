package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import java.util.Map;

/** Una versión de la política de severidad (MOD-H10a): umbrales por proveedor y
 * severidad por categoría. Inmutable; activar otra no modifica esta.
 * @param version número de versión, desde 1
 * @param thresholds umbrales por id de proveedor
 * @param categories severidad por categoría, por id de proveedor */
public record PolicyVersion(
    long version,
    Map<String, SeverityThresholds> thresholds,
    Map<String, Map<String, ModerationSeverity>> categories) {

  /** Primera versión posible. */
  private static final long FIRST = 1;

  /** Exige versión positiva y copia los mapas (null: vacío). */
  public PolicyVersion {
    if (version < FIRST) {
      throw new IllegalArgumentException("La versión empieza en 1");
    }
    if (thresholds == null) {
      thresholds = Map.of();
    }
    thresholds = Map.copyOf(thresholds);
    if (categories == null) {
      categories = Map.of();
    }
    categories = Map.copyOf(categories);
  }

  /** No pensado para extensión.
   * @return el clasificador que aplica esta política */
  public SeverityClassifier toClassifier() {
    return new SeverityClassifier(thresholds, categories);
  }
}
