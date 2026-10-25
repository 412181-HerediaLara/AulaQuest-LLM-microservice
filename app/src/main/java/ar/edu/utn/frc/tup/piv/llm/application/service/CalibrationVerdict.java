package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics;
import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Explica al docente, en lenguaje llano, por qué un modelo no alcanzó la precisión
 * requerida y qué puede hacer.
 * Solo usa puntajes y umbrales, nunca texto del modelo ni de los casos. */
final class CalibrationVerdict {
  /** Código de una corrida que terminó sin cumplir los umbrales. */
  static final String CODE = "PAR14_NOT_MET";
  /** Largo máximo de {@code failure_detail} en la tabla de corridas. */
  private static final int MAX_DETAIL_LENGTH = 280;
  /** Largo máximo del id de modelo dentro del mensaje. */
  private static final int MAX_MODEL_LENGTH = 40;
  /** Qué hacer cuando el modelo no aprueba. */
  private static final String ADVICE = " Cambiá de modelo o mejorá la rúbrica y el Golden Set.";
  /** Nombres en español de las dimensiones de la rúbrica global. */
  private static final Map<String, String> DIMENSION_LABELS =
      Map.of(
          "AUTONOMY", "Autonomía",
          "CLARITY", "Claridad",
          "PROGRESSION", "Progresión",
          "COMPLIANCE", "Cumplimiento",
          "EFFICIENCY", "Eficiencia");

  private CalibrationVerdict() { }

  /** Mayor desvío individual entre el modelo y el docente.
   * @param caseNumber caso, desde 1
   * @param dimension dimensión del desvío
   * @param error error absoluto */
  record Worst(int caseNumber, String dimension, int error) { }

  /** @param human puntajes del docente por caso
   * @param model puntajes del modelo por caso, en el mismo orden
   * @return el mayor desvío individual, o {@code null} si no hay datos comparables */
  static Worst worst(List<Map<String, Integer>> human, List<Map<String, Integer>> model) {
    int bestCase = -1;
    String bestDimension = null;
    int bestError = -1;
    for (int index = 0; index < Math.min(human.size(), model.size()); index++) {
      for (var entry : human.get(index).entrySet()) {
        Integer modelScore = model.get(index).get(entry.getKey());
        int error = modelScore == null ? 0 : Math.abs(modelScore - entry.getValue());
        if (error > bestError) {
          bestCase = index + 1;
          bestDimension = entry.getKey();
          bestError = error;
        }
      }
    }
    return bestDimension == null ? null : new Worst(bestCase, bestDimension, bestError);
  }

  /** @param modelId modelo evaluado
   * @param mae error medio ponderado de la corrida
   * @param maxError mayor error individual de la corrida
   * @param worst dónde ocurrió el mayor error, si se conoce
   * @return el mensaje para el usuario, o {@code null} si la corrida cumple PAR-14 */
  static String explain(String modelId, BigDecimal mae, int maxError, Worst worst) {
    return explain(modelId, mae, maxError, worst, CalibrationMetrics.Thresholds.DEFAULT);
  }

  /** @param modelId modelo evaluado
   * @param mae error medio ponderado de la corrida
   * @param maxError mayor error individual de la corrida
   * @param worst dónde ocurrió el mayor error, si se conoce
   * @param limits umbrales con los que se decidió la corrida
   * @return el mensaje para el usuario, o {@code null} si la corrida cumple PAR-14 */
  static String explain(String modelId, BigDecimal mae, int maxError, Worst worst,
      CalibrationMetrics.Thresholds limits) {
    boolean maeMet = mae.compareTo(limits.average()) <= 0;
    boolean individualMet = maxError <= limits.dimension();
    if (maeMet && individualMet) {
      return null;
    }
    String average = "en promedio se desvió " + decimal(mae) + " puntos del criterio docente";
    String maeLimit = "(máximo " + plain(limits.average()) + ")";
    String individual =
        "se alejó " + maxError + " puntos (máximo " + limits.dimension() + ")";
    String reasons;
    if (maeMet) {
      reasons = average + ", dentro del máximo de " + plain(limits.average())
          + ", pero" + where(worst, maxError) + individual;
    } else if (individualMet) {
      reasons = average + " " + maeLimit + ", aunque ningún caso se alejó más de "
          + limits.dimension();
    } else {
      reasons = average + " " + maeLimit + " y" + where(worst, maxError) + individual;
    }
    String detail = model(modelId) + " no alcanzó la precisión requerida: " + reasons + "." + ADVICE;
    return detail.length() <= MAX_DETAIL_LENGTH ? detail : detail.substring(0, MAX_DETAIL_LENGTH);
  }

  private static String plain(BigDecimal value) {
    return value.stripTrailingZeros().toPlainString();
  }

  private static String where(Worst worst, int maxError) {
    if (worst == null || worst.error() != maxError) {
      return " ";
    }
    return " en el caso " + worst.caseNumber() + ", dimensión "
        + DIMENSION_LABELS.getOrDefault(worst.dimension(), worst.dimension()) + ", ";
  }

  private static String model(String modelId) {
    if (modelId == null || modelId.isBlank()) {
      return "El modelo";
    }
    String id = modelId.trim();
    return "El modelo " + (id.length() > MAX_MODEL_LENGTH ? id.substring(0, MAX_MODEL_LENGTH) + "…" : id);
  }

  private static String decimal(BigDecimal value) {
    return String.format(Locale.forLanguageTag("es-AR"), "%.1f", value);
  }
}
