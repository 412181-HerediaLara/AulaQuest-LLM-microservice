package ar.edu.utn.frc.tup.piv.llm.moderation.application.dto;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationSeverity;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityThresholds;
import java.util.List;
import java.util.Map;

/** Lo que recomienda calibrar con las respuestas guardadas (MOD-H10b).
 * @param providers una entrada por proveedor habilitado */
public record PolicyCalibration(List<Provider> providers) {

  /** Copia inmutable. */
  public PolicyCalibration {
    providers = List.copyOf(providers);
  }

  /** @param provider id del proveedor
   * @param recommended umbrales y mapa por categoría recomendados
   * @param tally cómo bloquea el set de calibración con eso
   * @param matchesActive true si la política vigente ya es la recomendada */
  public record Provider(
      String provider, Recommended recommended, Tally tally, boolean matchesActive) {
  }

  /** @param byCategory true si decide por categoría y no por score
   * @param thresholds recomendados, o los vigentes si decide por categoría
   * @param categories severidad por categoría; vacío si decide por score */
  public record Recommended(
      boolean byCategory,
      SeverityThresholds thresholds,
      Map<String, ModerationSeverity> categories) {

    /** Copia inmutable. */
    public Recommended {
      categories = Map.copyOf(categories);
    }
  }

  /** @param blocked casos a bloquear que se bloquearon
   * @param blocking casos que debían bloquearse
   * @param falsePositives casos BAJA que se bloquearon */
  public record Tally(int blocked, int blocking, int falsePositives) {
  }
}
