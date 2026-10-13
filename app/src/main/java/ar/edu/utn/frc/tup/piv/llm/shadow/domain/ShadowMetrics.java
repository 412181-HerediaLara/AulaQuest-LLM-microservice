package ar.edu.utn.frc.tup.piv.llm.shadow.domain;

import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Dimension;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/** Compara la evaluación de una rúbrica candidata contra la de la baseline (la
 * activa del curso) sobre las mismas transcripciones. Función pura: no toca
 * base ni proveedor. <p>El puntaje final de cada versión usa los pesos de SU
 * rúbrica, porque cambiar pesos es justamente uno de los cambios que el shadow
 * quiere detectar. La divergencia de un caso es {@code candidata - baseline}
 * (con signo); el sesgo promedio dice si la candidata puntúa más alto (+). */
public final class ShadowMetrics {
  /** Cantidad de casos más divergentes que se incluyen en el resumen. */
  private static final int TOP_DIVERGENT = 5;
  /** Divisor para convertir un peso porcentual (0-100) en factor (0-1) al
   * calcular el score final. */
  private static final double WEIGHT_SCALE = 100.0;
  /** Escala usada para redondear los valores del resumen a dos decimales. */
  private static final double ROUNDING_SCALE = 100.0;

  private ShadowMetrics() { }

  /** Un caso ya evaluado con ambas versiones.
   * @param sourceRef referencia a la transcripción evaluada
   * @param baseline score por dimensión con la rúbrica baseline
   * @param candidate score por dimensión con la rúbrica candidata
   * @param human score por dimensión de referencia humana
   * @param errorCode motivo de falla */
  public record CaseOutcome(
      String sourceRef,
      Map<Dimension, Integer> baseline,
      Map<Dimension, Integer> candidate,
      Map<Dimension, Integer> human,
      String errorCode) {
    /** @return {@code true} si el caso falló al evaluarse */
    public boolean failed() {
      return errorCode != null;
    }
  }

  /** Diferencia de score final entre candidata y baseline para un caso.
   * @param sourceRef referencia a la transcripción evaluada
   * @param baselineFinal score final con la rúbrica baseline
   * @param candidateFinal score final con la rúbrica candidata
   * @param delta diferencia {@code candidateFinal - baselineFinal} */
  public record CaseDelta(
      String sourceRef, double baselineFinal, double candidateFinal, double delta) { }

  /** Umbrales de la recomendación: consejo para el docente, no automática.
   * @param divergenceThreshold divergencia desde la que se está "sobre umbral"
   * @param maxMae MAE máximo aceptado para recomendar avanzar a calibración
   * @param maxAbsBias sesgo absoluto máximo aceptado
   * @param maxFailedShare proporción máxima de casos fallidos aceptada */
  public record Criteria(
      double divergenceThreshold, double maxMae, double maxAbsBias, double maxFailedShare) { }

  /** Recomendación resultante de comparar la rúbrica candidata contra la
   * baseline. */
  public enum Recommendation {
    /** Los umbrales se cumplen: se puede avanzar a una calibración formal con
     * la candidata. */
    PROCEED_TO_CALIBRATION,
    /** Algún umbral no se cumple: conviene revisar la rúbrica candidata antes
     * de calibrar. */
    REVIEW,
    /** No hay suficientes casos comparados para emitir una recomendación
     * confiable. */
    INSUFFICIENT_DATA
  }

  public record Summary(
      int totalCases,
      int comparedCases,
      int failedCases,
      double mae,
      double bias,
      double maxDivergence,
      double shareOverThreshold,
      Double baselineMaeVsHuman,
      Double candidateMaeVsHuman,
      List<CaseDelta> mostDivergent,
      Recommendation recommendation) { }

  /** @param outcomes casos evaluados con ambas versiones (o fallidos)
   * @param baselineWeights pesos por dimensión de la rúbrica baseline
   * @param candidateWeights pesos por dimensión de la rúbrica candidata
   * @param criteria umbrales que definen la recomendación
   * @return el resumen agregado de la comparación entre baseline y candidata */
  public static Summary summarize(
      List<CaseOutcome> outcomes,
      Map<Dimension, Integer> baselineWeights,
      Map<Dimension, Integer> candidateWeights,
      Criteria criteria) {
    List<CaseOutcome> compared = outcomes.stream().filter(o -> !o.failed()).toList();
    int failed = outcomes.size() - compared.size();
    if (compared.isEmpty()) {
      return new Summary(
          outcomes.size(),
          0,
          failed,
          0,
          0,
          0,
          0,
          null,
          null,
          List.of(),
          Recommendation.INSUFFICIENT_DATA);
    }

    List<CaseDelta> deltas =
        compared.stream()
            .map(
                o -> {
                  double b = finalScore(o.baseline(), baselineWeights);
                  double c = finalScore(o.candidate(), candidateWeights);
                  return new CaseDelta(o.sourceRef(), round(b), round(c), round(c - b));
                })
            .toList();

    double mae = deltas.stream().mapToDouble(d -> Math.abs(d.delta())).average().orElse(0);
    double bias = deltas.stream().mapToDouble(CaseDelta::delta).average().orElse(0);
    double max = deltas.stream().mapToDouble(d -> Math.abs(d.delta())).max().orElse(0);
    double over =
        deltas.stream().filter(d -> Math.abs(d.delta()) > criteria.divergenceThreshold()).count()
            / (double) deltas.size();
    List<CaseDelta> top =
        deltas.stream()
            .sorted(Comparator.comparingDouble((CaseDelta d) -> Math.abs(d.delta())).reversed())
            .limit(TOP_DIVERGENT)
            .toList();

    List<CaseOutcome> withHuman = compared.stream().filter(o -> o.human() != null).toList();
    Double baselineVsHuman =
        withHuman.isEmpty() ? null : round(errorVsHuman(withHuman, true, baselineWeights));
    Double candidateVsHuman =
        withHuman.isEmpty() ? null : round(errorVsHuman(withHuman, false, candidateWeights));

    double failedShare = failed / (double) outcomes.size();
    boolean ok =
        mae <= criteria.maxMae()
            && Math.abs(bias) <= criteria.maxAbsBias()
            && failedShare <= criteria.maxFailedShare();
    return new Summary(
        outcomes.size(),
        compared.size(),
        failed,
        round(mae),
        round(bias),
        round(max),
        round(over),
        baselineVsHuman,
        candidateVsHuman,
        top,
        ok ? Recommendation.PROCEED_TO_CALIBRATION : Recommendation.REVIEW);
  }

  private static double errorVsHuman(
      List<CaseOutcome> cases, boolean useBaseline, Map<Dimension, Integer> weights) {
    return cases.stream()
        .mapToDouble(
            o ->
                Math.abs(
                    finalScore(useBaseline ? o.baseline() : o.candidate(), weights)
                        - finalScore(o.human(), weights)))
        .average()
        .orElse(0);
  }

  static double finalScore(Map<Dimension, Integer> scores, Map<Dimension, Integer> weights) {
    double total = 0;
    for (Dimension dimension : Dimension.values()) {
      total += scores.get(dimension) * weights.get(dimension) / WEIGHT_SCALE;
    }
    return total;
  }

  private static double round(double value) {
    return Math.round(value * ROUNDING_SCALE) / ROUNDING_SCALE;
  }
}
