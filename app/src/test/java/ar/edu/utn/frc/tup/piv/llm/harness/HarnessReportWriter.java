package ar.edu.utn.frc.tup.piv.llm.harness;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Arma el reporte Markdown del arnés de WS-J. Devuelve texto y no escribe archivos: quien lo
 * llama decide la ruta (por ejemplo, Compartido-Mac/analisis-calibracion/harness-medicion-FECHA.md).
 */
public final class HarnessReportWriter {

  /** Tope de duración por corrida que fija el plan (3 minutos). */
  public static final Duration RUN_TIME_TARGET = Duration.ofMinutes(3);

  private HarnessReportWriter() {
  }

  /**
   * Resultado agregado de una variante (modelo + skills; las anclas son obligatorias).
   *
   * @param name etiqueta, por ejemplo {@code qwen3.8-flash | skills=no}
   * @param runs corridas ejecutadas
   * @param technicalFailuresByCause fallas técnicas contadas por causa (timeout, 429, JSON inválido,
   *     finish_reason, tope de tiempo, etc.)
   * @param falseNegatives rechazos sobre golden sets de ruido puro
   * @param runDurations duración de cada corrida
   * @param calls llamadas al proveedor en total
   * @param tokens tokens totales consumidos
   */
  public record VariantResult(
      String name,
      int runs,
      Map<String, Integer> technicalFailuresByCause,
      int falseNegatives,
      List<Duration> runDurations,
      long calls,
      long tokens) {

    /** @return fallas técnicas totales */
    public int technicalFailures() {
      return technicalFailuresByCause.values().stream().mapToInt(Integer::intValue).sum();
    }
  }

  /**
   * Genera el reporte completo.
   *
   * @param title título del reporte, con la fecha de la tanda
   * @param variants resultados por variante
   * @return Markdown listo para guardar
   */
  public static String render(String title, List<VariantResult> variants) {
    List<String> lines = new ArrayList<>();
    lines.add("# " + title);
    lines.add("");
    lines.add("Meta: como mucho 3 % de calibraciones fallidas, con cota superior de Clopper-Pearson"
        + " al 95 %. Falla técnica y falso negativo por ruido cuentan; el rechazo legítimo no.");
    lines.add("");
    lines.add("| Variante | Corridas | Fallas técnicas | Cota sup. falla técnica | Falsos negativos"
        + " | Cota sup. total | p50 | p95 | Llamadas | Tokens |");
    lines.add("|---|---|---|---|---|---|---|---|---|---|");
    for (VariantResult v : variants) {
      int failures = v.technicalFailures() + v.falseNegatives();
      double upperTotal = v.runs() == 0 ? Double.NaN : HarnessStatistics.upperBound95(
          Math.min(failures, v.runs()), v.runs());
      double upperTechnical = v.runs() == 0 ? Double.NaN : HarnessStatistics.upperBound95(
          Math.min(v.technicalFailures(), v.runs()), v.runs());
      lines.add(String.format(Locale.ROOT,
          "| %s | %d | %d | %.2f %% | %d | %.2f %% | %s | %s | %d | %d |",
          v.name(), v.runs(), v.technicalFailures(), upperTechnical * 100,
          v.falseNegatives(), upperTotal * 100,
          format(percentile(v.runDurations(), 0.50)), format(percentile(v.runDurations(), 0.95)),
          v.calls(), v.tokens()));
    }
    lines.add("");
    lines.add("## Fallas técnicas por causa");
    lines.add("");
    for (VariantResult v : variants) {
      Map<String, Integer> sorted = new TreeMap<>(v.technicalFailuresByCause());
      lines.add("- " + v.name() + ": " + (sorted.isEmpty() ? "ninguna" : sorted.toString()));
    }
    lines.add("");
    lines.add("Duración contra el tope de " + RUN_TIME_TARGET.toMinutes() + " min: ver p50 y p95."
        + " Una variante que supera el tope en p50 no es elegible, aunque tenga 0 fallas.");
    return String.join("\n", lines) + "\n";
  }

  static Duration percentile(List<Duration> durations, double quantile) {
    if (durations.isEmpty()) {
      return Duration.ZERO;
    }
    List<Duration> sorted = new ArrayList<>(durations);
    sorted.sort(null);
    int index = (int) Math.ceil(quantile * sorted.size()) - 1;
    return sorted.get(Math.max(0, Math.min(index, sorted.size() - 1)));
  }

  private static String format(Duration duration) {
    return String.format(Locale.ROOT, "%.1f s", duration.toMillis() / 1000.0);
  }
}
