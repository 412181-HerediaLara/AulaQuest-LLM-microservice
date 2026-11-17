package ar.edu.utn.frc.tup.piv.llm.harness;

import ar.edu.utn.frc.tup.piv.llm.harness.HarnessGenerated.Case;
import ar.edu.utn.frc.tup.piv.llm.harness.HarnessGenerated.SetOutcome;
import ar.edu.utn.frc.tup.piv.llm.harness.HarnessGenerated.Summary;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Sección del reporte para {@code golden=generated}: devuelve Markdown y no escribe archivos. */
final class HarnessGeneratedReport {

  private HarnessGeneratedReport() {
  }

  /**
   * @param outcomes sets medidos, en el orden de generación
   * @param generationCalls llamadas de generación (generador y ensayo), aparte de las de calibración
   * @param calibrationCalls llamadas de calibración de los sets medidos
   * @param maxCalls tope de llamadas, que rige con todas
   * @return Markdown de la sección
   */
  static String render(List<SetOutcome> outcomes, long generationCalls, long calibrationCalls, long maxCalls) {
    List<String> lines = new ArrayList<>();
    lines.add("## Casos generados: sesgo del evaluador contra el objetivo");
    lines.add("");
    lines.add("Error con signo = mediana del evaluador − objetivo. Un caso supera el error final cuando su nota"
        + " final ponderada se aleja más de " + (int) HarnessGenerated.FINAL_ERROR_LIMIT + " puntos del objetivo.");
    lines.add("");
    lines.add("Llamadas de generación (propuesta y ensayo): " + generationCalls + ". Llamadas de calibración: "
        + calibrationCalls + ". Total: " + (generationCalls + calibrationCalls) + " de un tope de " + maxCalls
        + ".");
    lines.add("");
    int number = 0;
    for (SetOutcome outcome : outcomes) {
      number++;
      lines.add("### Set " + number + ": " + outcome.setName());
      lines.add("");
      lines.add("Veredicto: " + outcome.category() + (outcome.verdict().isBlank() ? "" : " (" + outcome.verdict() + ")"));
      lines.add("");
      if (!outcome.complete()) {
        lines.add("Sin medianas completas: el set no entra en las cifras.");
        lines.add("");
        continue;
      }
      lines.add("| Caso | Nivel | Dimensión | Objetivo | Mediana | Error | Ensayo | Ensayo − objetivo |");
      lines.add("|---|---|---|---|---|---|---|---|");
      for (int i = 0; i < outcome.cases().size(); i++) {
        Case generated = outcome.cases().get(i);
        Map<String, Integer> median = outcome.medians().get(i);
        for (Map.Entry<String, Integer> entry : generated.target().entrySet()) {
          Integer evaluated = median.get(entry.getKey());
          Integer rehearsal = generated.rehearsal().get(entry.getKey());
          lines.add(String.format(Locale.ROOT, "| %d | %s | %s | %d | %s | %s | %s | %s |", i + 1,
              generated.targetLevel(), entry.getKey(), entry.getValue(), evaluated == null ? "?" : evaluated,
              evaluated == null ? "?" : signed(evaluated - entry.getValue()),
              rehearsal == null ? "-" : rehearsal, rehearsal == null ? "-" : signed(rehearsal - entry.getValue())));
        }
      }
      lines.add("");
      lines.add("Error final con signo por caso: " + finals(outcome));
      lines.add("");
    }
    Summary total = HarnessGenerated.summarize(outcomes);
    lines.add("### Totales");
    lines.add("");
    lines.add("- Sets con medianas completas: " + total.sets() + " de " + outcomes.size() + "; casos: " + total.cases()
        + "; pares caso y dimensión: " + total.points() + ".");
    lines.add("- Sesgo medio con signo (evaluador − objetivo): " + decimal(total.meanBias()) + " puntos.");
    lines.add("- MAE contra el objetivo: " + (Double.isNaN(total.mae()) ? "sin datos"
        : String.format(Locale.ROOT, "%.1f", total.mae())) + " puntos.");
    lines.add("- Casos sobre el error final de " + (int) HarnessGenerated.FINAL_ERROR_LIMIT + ": "
        + total.casesOverLimit() + " de " + total.cases() + ".");
    lines.add("- Error máximo por dimensión: " + (total.maxErrorByDimension().isEmpty() ? "sin datos"
        : total.maxErrorByDimension().toString()) + ".");
    if (total.rehearsalCases() == 0) {
      lines.add("- Ensayo: no vino en las propuestas.");
    } else {
      lines.add("- Sesgo medio del ensayo (ensayo − objetivo): " + decimal(total.rehearsalBias())
          + " puntos, en " + total.rehearsalCases() + " casos.");
    }
    return String.join("\n", lines) + "\n";
  }

  private static String finals(SetOutcome outcome) {
    List<String> values = new ArrayList<>();
    for (int i = 0; i < outcome.cases().size(); i++) {
      values.add(signed(HarnessGenerated.finalError(outcome.weights(), outcome.cases().get(i).target(),
          outcome.medians().get(i))));
    }
    return String.join(", ", values);
  }

  private static String signed(double value) {
    return String.format(Locale.ROOT, "%+.1f", value).replace("+0.0", "0.0").replace("-0.0", "0.0");
  }

  private static String decimal(double value) {
    return Double.isNaN(value) ? "sin datos" : signed(value);
  }
}
