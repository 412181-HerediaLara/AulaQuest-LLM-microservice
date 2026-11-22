package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationLevels;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Explica al docente, en lenguaje llano, por qué un modelo no alcanzó la
 * precisión requerida y qué puede hacer. Solo usa puntajes y umbrales, nunca
 * texto del modelo ni de los casos. */
final class CalibrationVerdict {
  /** Código de una corrida que terminó sin cumplir los umbrales. */
  static final String CODE = "PAR14_NOT_MET";
  /** Largo máximo de {@code failure_detail} en la tabla de corridas. */
  private static final int MAX_DETAIL_LENGTH = 280;
  /** Largo máximo del id de modelo dentro del mensaje. */
  private static final int MAX_MODEL_LENGTH = 40;
  /** Cantidad de motivos que se muestran sin conjunción. */
  private static final int SINGLE_REASON = 1;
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
   * @return el mayor desvío individual, o {@code null} si no hay datos
   *     comparables */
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

  // @param modelId modelo evaluado @param mae error medio ponderado
  // @param maxError mayor error individual de una dimensión
  // @param maxCaseError mayor desvío de la nota final de un caso
  // @param worst dónde ocurrió el mayor error individual, si se conoce
  // @param limits umbrales con los que se decidió la corrida
  // @return el mensaje, o {@code null} si la corrida cumple los umbrales
  static String explain(String modelId, BigDecimal mae, int maxError, BigDecimal maxCaseError,
      Worst worst, CalibrationMetrics.Thresholds limits) {
    boolean maeMet = mae.compareTo(limits.average()) <= 0;
    boolean caseMet = maxCaseError.compareTo(BigDecimal.valueOf(limits.caseFinal())) <= 0;
    boolean individualMet = maxError <= limits.dimension();
    if (maeMet && caseMet && individualMet) {
      return null;
    }
    List<String> reasons = new ArrayList<>();
    if (!maeMet) {
      reasons.add("en promedio se desvió " + decimal(mae) + " puntos del criterio docente (máximo "
          + plain(limits.average()) + ")");
    }
    if (!caseMet) {
      reasons.add("la nota final de un caso se alejó " + decimal(maxCaseError)
          + " puntos (máximo " + limits.caseFinal() + ")");
    }
    if (!individualMet) {
      reasons.add(where(worst, maxError) + "se alejó " + maxError + " puntos (máximo "
          + limits.dimension() + ")");
    }
    String head = model(modelId) + " no alcanzó la precisión requerida: ";
    String motivos = join(reasons);
    if (head.length() + motivos.length() + 1 + ADVICE.length() <= MAX_DETAIL_LENGTH) {
      return head + motivos + "." + ADVICE;
    }
    // No entra: se recorta solo la parte de los motivos, "…" reemplaza
    // al punto y el ADVICE queda completo. La cabecera y el ADVICE son
    // fijos y acotados: el largo queda exactamente en MAX_DETAIL_LENGTH.
    int room = MAX_DETAIL_LENGTH - head.length() - 1 - ADVICE.length();
    return head + motivos.substring(0, room) + "…" + ADVICE;
  }

  /** Explica un rechazo del veredicto por niveles.
   * @param modelId modelo evaluado
   * @param metrics resultado de la corrida, con lo medido por nivel
   * @param rule condiciones por niveles con las que se decidió
   * @return el mensaje, o {@code null} si la corrida cumple las condiciones */
  static String explainLevels(String modelId, CalibrationMetrics.Result metrics,
      CalibrationLevels.Rule rule) {
    var outcome = metrics.levels();
    if (metrics.passed()) {
      return null;
    }
    List<String> reasons = new ArrayList<>();
    if (outcome.agreement().compareTo(rule.minAgreement()) < 0) {
      reasons.add("coincidió en el nivel del docente en el " + percent(outcome.agreement())
          + " % de las notas (mínimo " + percent(rule.minAgreement()) + " %)");
    }
    if (outcome.doubtfulCases() > 0) {
      reasons.add("el equipo dejó " + outcome.doubtfulCases()
          + (outcome.doubtfulCases() == 1 ? " caso en duda" : " casos en duda") + " (no cuentan como acierto)");
    }
    if (outcome.maxDistance() > rule.maxLevelDistance()) {
      reasons.add("en el caso " + outcome.distanceCase() + ", dimensión "
          + DIMENSION_LABELS.getOrDefault(outcome.distanceDimension(), outcome.distanceDimension())
          + ", se alejó " + outcome.maxDistance() + " niveles (máximo " + rule.maxLevelDistance() + ")");
    }
    if (metrics.maxCaseFinalError().compareTo(BigDecimal.valueOf(rule.maxCaseFinalError())) > 0) {
      reasons.add("la nota final del caso " + outcome.worstFinalCase() + " se alejó "
          + decimal(metrics.maxCaseFinalError()) + " puntos (máximo " + rule.maxCaseFinalError() + ")");
    }
    String head = model(modelId) + " no alcanzó la precisión requerida: ";
    String motivos = join(reasons);
    if (head.length() + motivos.length() + 1 + ADVICE.length() <= MAX_DETAIL_LENGTH) {
      return head + motivos + "." + ADVICE;
    }
    int room = MAX_DETAIL_LENGTH - head.length() - 1 - ADVICE.length();
    return head + motivos.substring(0, room) + "…" + ADVICE;
  }

  private static String percent(BigDecimal fraction) {
    return fraction.movePointRight(2).setScale(0, java.math.RoundingMode.HALF_UP).toPlainString();
  }

  private static String join(List<String> reasons) {
    if (reasons.size() == SINGLE_REASON) {
      return reasons.get(0);
    }
    return String.join(", ", reasons.subList(0, reasons.size() - 1))
        + " y " + reasons.get(reasons.size() - 1);
  }

  private static String plain(BigDecimal value) {
    return value.stripTrailingZeros().toPlainString();
  }

  /** @param worst mayor desvío individual conocido, o {@code null}
   * @param maxError mayor error individual de la corrida
   * @return el sujeto del desvío individual: el caso y la dimensión si se
   *     conocen */
  private static String where(Worst worst, int maxError) {
    if (worst == null || worst.error() != maxError) {
      return "una dimensión ";
    }
    return "en el caso " + worst.caseNumber() + ", dimensión "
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
