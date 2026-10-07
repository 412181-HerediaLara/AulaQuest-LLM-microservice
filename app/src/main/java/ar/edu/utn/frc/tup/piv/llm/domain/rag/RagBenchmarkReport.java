package ar.edu.utn.frc.tup.piv.llm.domain.rag;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Reporte en markdown de una corrida de benchmarking (#4006): KPIs de la
 * épica marcados como cumplidos o no, y las consultas que fallaron con su
 * motivo. Cálculo puro, sin Spring. */
public final class RagBenchmarkReport {
  /** recall@3 mínimo de la épica. */
  static final BigDecimal MIN_RECALL = new BigDecimal("0.85");
  /** Separador de celdas de una tabla markdown. */
  private static final String CELL = " | ";
  /** Escala de las tasas, igual que {@code NUMERIC(5,4)} de la corrida. */
  private static final int RATIO_SCALE = 4;
  /** Factor para expresar una tasa como porcentaje. */
  private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

  private RagBenchmarkReport() { }

  /** Datos de la corrida que no viajan en {@link RagBenchmarkRun}.
   * @param commit commit del código con que se corrió
   * @param policy política de respaldo usada
   * @param corpus descripción del set de consultas */
  public record Context(String commit, SupportPolicy policy, String corpus) { }

  /** @param run corrida a reportar
   * @param cases casos de la corrida, para saber qué esperaba cada consulta
   * @param context commit, política y corpus de la corrida
   * @return el reporte en markdown */
  public static String markdown(RagBenchmarkRun run, List<RagBenchmarkCase> cases, Context context) {
    Map<UUID, RagBenchmarkCase> byId =
        cases.stream().collect(Collectors.toMap(RagBenchmarkCase::id, Function.identity()));
    BigDecimal citeOrAbstain = citedOrAbstained(run.details());
    SupportPolicy policy = context.policy();
    List<String> lines = new ArrayList<>();
    lines.add("# Reporte de la última corrida del benchmark RAG (#4006)");
    lines.add("");
    lines.add("- **Fecha:** " + run.executedAt());
    lines.add("- **Commit:** `" + context.commit() + "`");
    lines.add("- **Corrida:** `" + run.id() + "`");
    lines.add("- **Corpus:** " + context.corpus());
    lines.add(String.format(Locale.ROOT, "- **Política:** `min_score = %s`, `top_k = %d`, `min_chunks = %d`",
        policy.minScore(), policy.topK(), policy.minChunks()));
    lines.add("- **Casos evaluados:** " + run.totalCases() + ", cumplidos: " + run.successfulCases());
    lines.add("");
    lines.add("## KPIs de EP-09");
    lines.add("");
    lines.add("| KPI | Valor | Objetivo | Estado |");
    lines.add("|---|---:|---:|:---:|");
    lines.add(row("recall@3", percent(run.recallAt3()), "≥ 85 %",
        run.recallAt3().compareTo(MIN_RECALL) >= 0));
    lines.add(row("Cita o abstención", percent(citeOrAbstain), "100 %",
        citeOrAbstain.compareTo(BigDecimal.ONE) == 0));
    lines.add(row("Cruces entre cohortes", String.valueOf(run.crossCohortViolations()), "0",
        run.crossCohortViolations() == 0));
    lines.add("");
    lines.add("Tasa de cita: " + percent(run.citationRate()) + " · tasa de abstención: "
        + percent(run.abstentionRate()) + " · KPI de la corrida (`kpi_achieved`): "
        + (run.kpiAchieved() ? "cumplido" : "no cumplido"));
    lines.add("");
    List<RagCaseResult> failed = run.details().stream().filter(r -> !r.success()).toList();
    lines.add("## Consultas fallidas (" + failed.size() + ")");
    lines.add("");
    if (failed.isEmpty()) {
      lines.add("Ninguna.");
    } else {
      lines.add("| Consulta | Motivo |");
      lines.add("|---|---|");
      failed.forEach(
          result -> lines.add("| " + result.queryText().replace("|", "\\|") + " | "
              + reason(result, byId.get(result.caseId())) + " |"));
    }
    return String.join("\n", lines) + "\n";
  }

  /** @param result resultado de la consulta
   * @param item caso que la definió, o {@code null} si no se encontró
   * @return por qué la consulta no cumplió su expectativa */
  static String reason(RagCaseResult result, RagBenchmarkCase item) {
    if (result.crossCohortViolation()) {
      return "Recuperó un fragmento de otra cohorte (la corrida se cortó acá)";
    }
    if (item != null && item.expectAbstention()) {
      return "Debía abstenerse y respondió sin respaldo";
    }
    if (result.abstained()) {
      return "Se abstuvo aunque el material tiene la respuesta";
    }
    return "La fuente esperada no apareció en el top-3";
  }

  /** Cita o abstención (EP-09): las respuestas sin la fuente esperada no cuentan.
   * {@code citation_rate + abstention_rate} siempre suma 1 y no sirve para esto.
   * @param details resultados de la corrida
   * @return proporción que citó la fuente esperada o se abstuvo */
  static BigDecimal citedOrAbstained(List<RagCaseResult> details) {
    if (details.isEmpty()) {
      return BigDecimal.ZERO;
    }
    long ok = details.stream().filter(r -> r.abstained() || r.success()).count();
    return BigDecimal.valueOf(ok)
        .divide(BigDecimal.valueOf(details.size()), RATIO_SCALE, RoundingMode.HALF_UP);
  }

  private static String row(String kpi, String value, String target, boolean met) {
    return String.join(CELL, "| " + kpi, value, target, (met ? "✓" : "✗") + " |");
  }

  private static String percent(BigDecimal ratio) {
    return ratio.multiply(HUNDRED).setScale(1, RoundingMode.HALF_UP).toPlainString()
        .replace('.', ',') + " %";
  }

}
