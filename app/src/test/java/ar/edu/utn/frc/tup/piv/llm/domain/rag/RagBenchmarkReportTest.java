package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** #4006 — reporte en markdown de una corrida del benchmark. */
class RagBenchmarkReportTest {
  private static final UUID COHORT = UUID.randomUUID();
  private static final RagBenchmarkReport.Context CONTEXT =
      new RagBenchmarkReport.Context("abc1234", new SupportPolicy(0.82, 8, 1), "corpus sintético");

  private static RagBenchmarkCase answer(String query) {
    return new RagBenchmarkCase(UUID.randomUUID(), COHORT, query, UUID.randomUUID(), null, 1, false, true);
  }

  private static RagBenchmarkCase abstention(String query) {
    return new RagBenchmarkCase(UUID.randomUUID(), COHORT, query, null, null, null, true, true);
  }

  private static RagCaseResult result(
      RagBenchmarkCase item, boolean success, int rank, boolean abstained, boolean cross) {
    return new RagCaseResult(item.id(), item.queryText(), success, rank, abstained, cross, List.of());
  }

  private static RagBenchmarkRun run(
      String recall, String citation, String abstention, int cross, List<RagCaseResult> details) {
    long successes = details.stream().filter(RagCaseResult::success).count();
    return new RagBenchmarkRun(
        UUID.randomUUID(), COHORT, OffsetDateTime.parse("2026-10-07T18:00:00Z"), details.size(),
        (int) successes, new BigDecimal(recall), new BigDecimal(citation), new BigDecimal(abstention),
        cross, cross == 0 && new BigDecimal(recall).compareTo(new BigDecimal("0.85")) >= 0, details);
  }

  @Test
  @DisplayName("Una corrida que cumple todo marca los tres KPIs y no lista fallas")
  void aPassingRunMarksEveryKpi() {
    RagBenchmarkCase hit = answer("¿Qué es una pila?");
    RagBenchmarkCase abstain = abstention("¿Cómo se despliega Kafka?");
    String md =
        RagBenchmarkReport.markdown(
            run("1.0000", "0.5000", "0.5000", 0,
                List.of(result(hit, true, 1, false, false), result(abstain, true, 0, true, false))),
            List.of(hit, abstain),
            CONTEXT);

    assertThat(md)
        .contains("**Commit:** `abc1234`", "`min_score = 0.82`", "2026-10-07T18:00Z")
        .contains("| recall@3 | 100,0 % | ≥ 85 % | ✓ |")
        .contains("| Cita o abstención | 100,0 % | 100 % | ✓ |")
        .contains("| Cruces entre cohortes | 0 | 0 | ✓ |")
        .contains("KPI de la corrida (`kpi_achieved`): cumplido")
        .contains("## Consultas fallidas (0)", "Ninguna.");
  }

  @Test
  @DisplayName("Un KPI no cumplido se marca ✗ y cada falla dice su motivo")
  void aFailingRunExplainsEachFailedQuery() {
    RagBenchmarkCase missed = answer("¿Qué es un heap | binario?");
    RagBenchmarkCase overAbstained = answer("¿Qué es un árbol AVL?");
    RagBenchmarkCase unsupported = abstention("¿Cuál es la capital de Mongolia?");
    String md =
        RagBenchmarkReport.markdown(
            run("0.0000", "0.6667", "0.3333", 0,
                List.of(
                    result(missed, false, 0, false, false),
                    result(overAbstained, false, 0, true, false),
                    result(unsupported, false, 0, false, false))),
            List.of(missed, overAbstained, unsupported),
            CONTEXT);

    assertThat(md)
        .contains("| recall@3 | 0,0 % | ≥ 85 % | ✗ |")
        // Solo el AVL se abstuvo: el heap y la de Mongolia respondieron sin la fuente esperada.
        .contains("| Cita o abstención | 33,3 % | 100 % | ✗ |")
        .contains("KPI de la corrida (`kpi_achieved`): no cumplido")
        .contains("## Consultas fallidas (3)")
        .contains("| ¿Qué es un heap \\| binario? | La fuente esperada no apareció en el top-3 |")
        .contains("| ¿Qué es un árbol AVL? | Se abstuvo aunque el material tiene la respuesta |")
        .contains("| ¿Cuál es la capital de Mongolia? | Debía abstenerse y respondió sin respaldo |");
  }

  @Test
  @DisplayName("Un cruce entre cohortes se marca ✗ y señala la consulta que lo produjo")
  void aCrossCohortRunPointsAtTheQuery() {
    RagBenchmarkCase leaked = answer("¿Qué es una cola?");
    String md =
        RagBenchmarkReport.markdown(
            run("0.0000", "1.0000", "0.0000", 1, List.of(result(leaked, false, 0, false, true))),
            List.of(leaked),
            CONTEXT);

    assertThat(md)
        .contains("| Cruces entre cohortes | 1 | 0 | ✗ |")
        .contains("| ¿Qué es una cola? | Recuperó un fragmento de otra cohorte (la corrida se cortó acá) |");
  }

  @Test
  void aRunWithoutDetailsHasNoCiteOrAbstainRate() {
    assertThat(RagBenchmarkReport.citedOrAbstained(List.of())).isEqualTo(BigDecimal.ZERO);
  }

  @Test
  void aResultWithoutItsCaseFallsBackToTheRetrievalReason() {
    RagBenchmarkCase item = answer("x");
    assertThat(RagBenchmarkReport.reason(result(item, false, 0, false, false), null))
        .isEqualTo("La fuente esperada no apareció en el top-3");
  }
}
