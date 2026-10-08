package ar.edu.utn.frc.tup.piv.llm.it;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagBenchmarkCase;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagBenchmarkRun;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagCaseResult;
import java.math.BigDecimal;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * #4005 — fila de la tabla de calibración del umbral de abstención para una corrida del runner de
 * Lara, y la regla con la que se propone el valor por defecto.
 *
 * @param minScore umbral de similitud probado
 * @param recallAt3 recall@3 de la corrida
 * @param unsupportedAnswers casos que esperaban abstención y se respondieron (respuestas sin respaldo)
 * @param correctAbstentions casos que esperaban abstención y se abstuvieron
 * @param abstentionCases casos que esperaban abstención
 * @param wrongAbstentions casos con respuesta esperada en los que se abstuvo
 */
record RagThresholdCalibration(
    double minScore,
    BigDecimal recallAt3,
    int unsupportedAnswers,
    int correctAbstentions,
    int abstentionCases,
    int wrongAbstentions) {

  /** recall@3 mínimo que exige la épica. */
  static final BigDecimal MIN_RECALL = new BigDecimal("0.85");

  static RagThresholdCalibration of(double minScore, List<RagBenchmarkCase> cases, RagBenchmarkRun run) {
    Map<UUID, RagBenchmarkCase> byId =
        cases.stream().collect(Collectors.toMap(RagBenchmarkCase::id, Function.identity()));
    int correct = 0;
    int unsupported = 0;
    int wrong = 0;
    int abstentionCases = 0;
    for (RagCaseResult result : run.details()) {
      RagBenchmarkCase item = byId.get(result.caseId());
      if (item.expectAbstention()) {
        abstentionCases++;
        if (result.abstained()) {
          correct++;
        } else {
          unsupported++;
        }
      } else if (result.abstained()) {
        wrong++;
      }
    }
    return new RagThresholdCalibration(minScore, run.recallAt3(), unsupported, correct, abstentionCases, wrong);
  }

  boolean meetsRecall() {
    return recallAt3.compareTo(MIN_RECALL) >= 0;
  }

  /**
   * Regla de la propuesta: entre los umbrales que mantienen recall@3 ≥ 85 %, el que más abstenciones
   * correctas logra; ante empate, el de mayor recall@3 y después el más bajo (más margen de recall).
   */
  static Optional<RagThresholdCalibration> recommend(List<RagThresholdCalibration> rows) {
    return rows.stream()
        .filter(RagThresholdCalibration::meetsRecall)
        .max(
            Comparator.comparingInt(RagThresholdCalibration::correctAbstentions)
                .thenComparing(RagThresholdCalibration::recallAt3)
                .thenComparing(Comparator.comparingDouble(RagThresholdCalibration::minScore).reversed()));
  }
}
