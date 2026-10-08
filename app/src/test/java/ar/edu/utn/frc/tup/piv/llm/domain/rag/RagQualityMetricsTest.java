package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Cálculo puro de los KPIs de una corrida de benchmarking RAG. */
class RagQualityMetricsTest {
  private static final UUID COHORT = UUID.randomUUID();

  private static RagBenchmarkCase answerCase() {
    return new RagBenchmarkCase(
        UUID.randomUUID(), COHORT, "consulta", UUID.randomUUID(), null, null, false, true);
  }

  private static RagBenchmarkCase abstentionCase() {
    return new RagBenchmarkCase(
        UUID.randomUUID(), COHORT, "consulta capciosa", null, null, null, true, true);
  }

  private static RagCaseResult result(
      RagBenchmarkCase item, boolean success, int rank, boolean abstained, boolean cross) {
    return new RagCaseResult(
        item.id(), item.queryText(), success, rank, abstained, cross, List.of(UUID.randomUUID()));
  }

  @Test
  void computesRecallAtThreeCitationAndAbstentionRates() {
    List<RagBenchmarkCase> cases = new ArrayList<>();
    List<RagCaseResult> results = new ArrayList<>();
    // 3 con respuesta: 2 aciertos (rank 1 y 3), 1 fallo.
    for (int i = 0; i < 3; i++) {
      RagBenchmarkCase item = answerCase();
      cases.add(item);
      int rank = i == 0 ? 1 : (i == 1 ? 3 : 0);
      results.add(result(item, rank > 0, rank, false, false));
    }
    // 1 de abstención, correcta.
    RagBenchmarkCase abstention = abstentionCase();
    cases.add(abstention);
    results.add(result(abstention, true, 0, true, false));

    RagQualityMetrics metrics = RagQualityMetrics.compute(cases, results);

    assertThat(metrics.totalCases()).isEqualTo(4);
    assertThat(metrics.successfulCases()).isEqualTo(3);
    assertThat(metrics.recallAt3()).isEqualByComparingTo(new BigDecimal("0.6667"));
    assertThat(metrics.citationRate()).isEqualByComparingTo(new BigDecimal("0.7500"));
    assertThat(metrics.abstentionRate()).isEqualByComparingTo(new BigDecimal("0.2500"));
    assertThat(metrics.crossCohortViolations()).isZero();
    assertThat(metrics.kpiAchieved()).isFalse();
  }

  @Test
  void achievesTheKpiWhenRecallIsHighAndThereAreNoCrossings() {
    List<RagBenchmarkCase> cases = new ArrayList<>();
    List<RagCaseResult> results = new ArrayList<>();
    // 20 con respuesta, 18 aciertos => recall 0.90.
    for (int i = 0; i < 20; i++) {
      RagBenchmarkCase item = answerCase();
      cases.add(item);
      results.add(result(item, i < 18, i < 18 ? 1 : 0, false, false));
    }
    RagQualityMetrics metrics = RagQualityMetrics.compute(cases, results);
    assertThat(metrics.recallAt3()).isEqualByComparingTo(new BigDecimal("0.9000"));
    assertThat(metrics.kpiAchieved()).isTrue();
  }

  @Test
  void failsTheKpiWhenThereIsAnyCrossCohortViolation() {
    RagBenchmarkCase item = answerCase();
    RagCaseResult cross = result(item, true, 1, false, true);
    RagQualityMetrics metrics = RagQualityMetrics.compute(List.of(item), List.of(cross));
    assertThat(metrics.crossCohortViolations()).isEqualTo(1);
    assertThat(metrics.kpiAchieved()).isFalse();
  }

  @Test
  void anAbstainedAnswerCaseDoesNotCountAsAHit() {
    RagBenchmarkCase item = answerCase();
    RagCaseResult abstained = result(item, false, 1, true, false);
    RagQualityMetrics metrics = RagQualityMetrics.compute(List.of(item), List.of(abstained));
    assertThat(metrics.recallAt3()).isEqualByComparingTo(BigDecimal.ZERO);
    assertThat(metrics.abstentionRate()).isEqualByComparingTo(BigDecimal.ONE);
  }

  @Test
  void returnsZeroRatesWhenThereIsNoDenominator() {
    RagQualityMetrics metrics = RagQualityMetrics.compute(List.of(), List.of());
    assertThat(metrics.totalCases()).isZero();
    assertThat(metrics.recallAt3()).isEqualByComparingTo(BigDecimal.ZERO);
    assertThat(metrics.citationRate()).isEqualByComparingTo(BigDecimal.ZERO);
    assertThat(metrics.abstentionRate()).isEqualByComparingTo(BigDecimal.ZERO);
    assertThat(metrics.kpiAchieved()).isFalse();
  }

  @Test
  void ignoresResultsWithoutAMatchingCase() {
    RagCaseResult orphan =
        new RagCaseResult(UUID.randomUUID(), "huerfano", true, 1, false, false, List.of());
    RagQualityMetrics metrics = RagQualityMetrics.compute(List.of(), List.of(orphan));
    assertThat(metrics.successfulCases()).isEqualTo(1);
    assertThat(metrics.recallAt3()).isEqualByComparingTo(BigDecimal.ZERO);
  }

  @Test
  void anAbstentionOnlyRunHasZeroRecallAndFailsTheKpi() {
    RagBenchmarkCase item = abstentionCase();
    RagCaseResult result = result(item, true, 0, true, false);
    RagQualityMetrics metrics = RagQualityMetrics.compute(List.of(item), List.of(result));
    assertThat(metrics.recallAt3()).isEqualByComparingTo(BigDecimal.ZERO);
    assertThat(metrics.abstentionRate()).isEqualByComparingTo(BigDecimal.ONE);
    assertThat(metrics.kpiAchieved()).isFalse();
  }

  @Test
  void totalCasesCountsTheEvaluatedCasesNotTheActiveSet() {
    RagBenchmarkCase evaluated = answerCase();
    RagBenchmarkCase notEvaluated = answerCase();
    RagCaseResult result = result(evaluated, true, 1, false, false);
    RagQualityMetrics metrics =
        RagQualityMetrics.compute(List.of(evaluated, notEvaluated), List.of(result));
    assertThat(metrics.totalCases()).isEqualTo(1);
  }
}
