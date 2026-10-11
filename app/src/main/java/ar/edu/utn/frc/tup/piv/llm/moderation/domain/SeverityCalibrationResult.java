package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import java.util.List;
import java.util.Map;

/** Resultado de calibrar un proveedor: la tabla y lo que se recomienda.
 * @param provider id del proveedor
 * @param chosen fila con la recomendación aplicada
 * @param thresholds umbrales recomendados (o los vigentes, si va por categoría)
 * @param categories mapa recomendado; vacío si el proveedor usa umbrales
 * @param rows tabla por umbral MEDIA; vacía si decide por categoría */
public record SeverityCalibrationResult(
    String provider,
    SeverityCalibrationRow chosen,
    SeverityThresholds thresholds,
    Map<String, ModerationSeverity> categories,
    List<SeverityCalibrationRow> rows) {

  /** Copia las colecciones para que el resultado sea inmutable. */
  public SeverityCalibrationResult {
    if (categories == null) {
      categories = Map.of();
    }
    categories = Map.copyOf(categories);
    if (rows == null) {
      rows = List.of();
    }
    rows = List.copyOf(rows);
  }

  /** @return true si el proveedor decide por categoría y no por score */
  public boolean byCategory() {
    return !categories.isEmpty();
  }
}
