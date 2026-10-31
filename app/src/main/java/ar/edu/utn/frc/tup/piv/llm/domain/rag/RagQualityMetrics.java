package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

// KPIs agregados de una corrida de benchmarking RAG (LLM-EP09-H08). Cálculo
// puro.
// recall@3 = aciertos / casos con respuesta esperada; citation_rate = casos no
// abstenidos / casos evaluados; abstention_rate = abstenidos / casos evaluados;
// total_cases cuenta los casos efectivamente evaluados (la corrida puede
// abortar).
public record RagQualityMetrics(
    int totalCases,
    int successfulCases,
    BigDecimal recallAt3,
    BigDecimal citationRate,
    BigDecimal abstentionRate,
    int crossCohortViolations,
    boolean kpiAchieved) {

  /** Escala decimal de las tasas, alineada con {@code NUMERIC(5,4)}. */
  private static final int SCALE = 4;

  /** Posición mínima válida del acierto dentro del top-3. */
  private static final int RANK_MIN = 1;

  /** Posición máxima válida del acierto dentro del top-3 (recall@3). */
  private static final int RANK_MAX = 3;

  /** Umbral mínimo de recall@3 exigido por la cátedra. */
  private static final BigDecimal MIN_RECALL = new BigDecimal("0.85");

  /** Calcula los KPIs de los casos definidos y los resultados evaluados. Una
   * corrida puede cortarse ante un cruce de cohorte.
   * @param cases casos activos de la cohorte
   * @param results resultados evaluados hasta el momento
   * @return las métricas agregadas de la corrida */
  public static RagQualityMetrics compute(
      List<RagBenchmarkCase> cases, List<RagCaseResult> results) {
    Map<UUID, RagBenchmarkCase> byCase = new HashMap<>();
    int answerCases = index(cases, byCase);
    Counts counts = classify(results, byCase);
    BigDecimal recall = ratio(counts.hits(), answerCases);
    boolean kpi = recall.compareTo(MIN_RECALL) >= 0 && counts.violations() == 0;
    return new RagQualityMetrics(
        results.size(),
        counts.successes(),
        recall,
        ratio(counts.nonAbstained(), results.size()),
        ratio(counts.abstained(), results.size()),
        counts.violations(),
        kpi);
  }

  /** Indexa los casos y cuenta cuántos esperan una respuesta.
   * @param cases casos activos
   * @param byCase mapa a completar, caseId → caso
   * @return la cantidad de casos con respuesta esperada */
  private static int index(List<RagBenchmarkCase> cases, Map<UUID, RagBenchmarkCase> byCase) {
    int answerCases = 0;
    for (RagBenchmarkCase item : cases) {
      byCase.put(item.id(), item);
      if (!item.expectAbstention()) {
        answerCases++;
      }
    }
    return answerCases;
  }

  /** Acumula los conteos de una lista de resultados ya evaluados.
   * @param results resultados evaluados
   * @param byCase casos indexados por id
   * @return los conteos de la corrida */
  private static Counts classify(
      List<RagCaseResult> results, Map<UUID, RagBenchmarkCase> byCase) {
    int hits = 0;
    int successes = 0;
    int abstained = 0;
    int nonAbstained = 0;
    int violations = 0;
    for (RagCaseResult result : results) {
      if (result.success()) {
        successes++;
      }
      if (result.abstained()) {
        abstained++;
      } else {
        nonAbstained++;
      }
      if (result.crossCohortViolation()) {
        violations++;
      }
      if (isHit(byCase.get(result.caseId()), result)) {
        hits++;
      }
    }
    return new Counts(hits, successes, abstained, nonAbstained, violations);
  }

  /** @param expected caso esperado, o {@code null}
   * @param result resultado evaluado
   * @return {@code true} si el acierto cuenta para recall@3 */
  private static boolean isHit(RagBenchmarkCase expected, RagCaseResult result) {
    return expected != null
        && !expected.expectAbstention()
        && !result.abstained()
        && result.rankFound() >= RANK_MIN
        && result.rankFound() <= RANK_MAX;
  }

  /** @param numerator cantidad de casos que cumplen la condición
   * @param denominator cantidad total de casos considerados
   * @return la tasa con escala fija, o cero si el denominador es cero */
  private static BigDecimal ratio(int numerator, int denominator) {
    if (denominator == 0) {
      return BigDecimal.ZERO.setScale(SCALE, RoundingMode.HALF_UP);
    }
    return BigDecimal.valueOf(numerator)
        .divide(BigDecimal.valueOf(denominator), SCALE, RoundingMode.HALF_UP);
  }

  /** Conteos acumulados de una corrida.
   * @param hits aciertos que cuentan para recall@3
   * @param successes casos que cumplieron su expectativa
   * @param abstained casos con abstención
   * @param nonAbstained casos con cita
   * @param violations cruces de cohorte detectados */
  private record Counts(int hits, int successes, int abstained, int nonAbstained, int violations) { }
}
