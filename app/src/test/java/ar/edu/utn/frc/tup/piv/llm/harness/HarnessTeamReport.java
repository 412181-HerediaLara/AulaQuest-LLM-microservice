package ar.edu.utn.frc.tup.piv.llm.harness;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Sección «Equipo» del reporte del arnés: por corrida, cuántos casos tuvieron acuerdo entre A y B, cuántos resolvió
 * el árbitro, cuántos quedaron en duda, las llamadas por caso de cada miembro, el efecto del paquete docente (si el
 * servicio lo mide) y la duración. Devuelve texto; quien lo llama decide dónde escribirlo.
 */
final class HarnessTeamReport {

  private static final String NO_EFFECT = "—";
  private static final double PERCENT = 100.0;

  private HarnessTeamReport() { }

  /**
   * Una corrida del equipo.
   *
   * @param variant etiqueta de la variante, por ejemplo {@code skills=no}
   * @param index número de corrida dentro de la variante
   * @param setName set de golden de la corrida
   * @param durationMs duración de la corrida
   * @param stats cifras del equipo en la corrida
   */
  record Row(String variant, int index, String setName, long durationMs, HarnessTeamStats stats) { }

  /**
   * @param models descripción de los miembros, por ejemplo {@code A=deepseek · B=luna · árbitro=qwen}
   * @param rows corridas con equipo, en orden de ejecución
   * @return Markdown con una tabla por variante y sus totales; vacío si no hay corridas
   */
  static String render(String models, List<Row> rows) {
    if (rows.isEmpty()) {
      return "";
    }
    Map<String, List<Row>> byVariant = new LinkedHashMap<>();
    rows.forEach(row -> byVariant.computeIfAbsent(row.variant(), key -> new ArrayList<>()).add(row));
    StringBuilder out = new StringBuilder("## Equipo de evaluación\n\n").append(models).append("\n\n");
    byVariant.forEach((variant, variantRows) -> {
      out.append("### Variante ").append(variant).append("\n\n")
          .append("| Corrida | Set | Casos | Acuerdo A–B | Árbitro (CHOSEN) | Duda (DOUBT) | Solo A"
              + " | Llamadas/caso A | Llamadas/caso B | Llamadas/caso árbitro | Efecto | Duración |\n")
          .append("|---|---|---|---|---|---|---|---|---|---|---|---|\n");
      variantRows.forEach(row -> out.append(line(Integer.toString(row.index()), row.setName(), row.stats(),
          effectOf(row.stats()), seconds(row.durationMs()))));
      out.append(line("**Total**", "", total(variantRows), effectsOf(variantRows),
          seconds(variantRows.stream().mapToLong(Row::durationMs).sum()))).append('\n');
      out.append(shares(variantRows)).append("\n\n");
    });
    return out.toString();
  }

  private static HarnessTeamStats total(List<Row> rows) {
    int cases = 0;
    int agreed = 0;
    int chosen = 0;
    int doubt = 0;
    int soloA = 0;
    long callsA = 0;
    long callsB = 0;
    long callsArbiter = 0;
    for (Row row : rows) {
      HarnessTeamStats stats = row.stats();
      cases += stats.cases();
      agreed += stats.agreed();
      chosen += stats.chosen();
      doubt += stats.doubt();
      soloA += stats.soloA();
      callsA += stats.callsA();
      callsB += stats.callsB();
      callsArbiter += stats.callsArbiter();
    }
    return new HarnessTeamStats(cases, agreed, chosen, doubt, soloA, callsA, callsB, callsArbiter, null);
  }

  private static String line(String run, String set, HarnessTeamStats stats, String effect, String duration) {
    return String.format(Locale.ROOT, "| %s | %s | %d | %d | %d | %d | %d | %.1f | %.1f | %.1f | %s | %s |%n",
        run, set, stats.cases(), stats.agreed(), stats.chosen(), stats.doubt(), stats.soloA(),
        stats.callsPerCaseA(), stats.callsPerCaseB(), stats.callsPerCaseArbiter(), effect, duration);
  }

  private static String shares(List<Row> rows) {
    HarnessTeamStats total = total(rows);
    if (total.cases() == 0) {
      return "Sin casos medidos.";
    }
    return String.format(Locale.ROOT,
        "Sobre %d casos: acuerdo A–B %.1f %%, resueltos por el árbitro %.1f %%, en duda %.1f %%, solo A %.1f %%."
            + " Llamadas por caso: A %.1f, B %.1f, árbitro %.1f.",
        total.cases(), share(total.agreed(), total.cases()), share(total.chosen(), total.cases()),
        share(total.doubt(), total.cases()), share(total.soloA(), total.cases()), total.callsPerCaseA(),
        total.callsPerCaseB(), total.callsPerCaseArbiter());
  }

  private static double share(int part, int whole) {
    return PERCENT * part / whole;
  }

  private static String effectOf(HarnessTeamStats stats) {
    return stats.effect() == null || stats.effect().isBlank() ? NO_EFFECT : stats.effect();
  }

  private static String effectsOf(List<Row> rows) {
    Map<String, Integer> counts = new LinkedHashMap<>();
    rows.stream().map(Row::stats).map(HarnessTeamReport::effectOf).filter(effect -> !NO_EFFECT.equals(effect))
        .forEach(effect -> counts.merge(effect, 1, Integer::sum));
    return counts.isEmpty() ? NO_EFFECT : counts.toString();
  }

  private static String seconds(long millis) {
    return String.format(Locale.ROOT, "%.1f s", millis / 1000.0);
  }
}
