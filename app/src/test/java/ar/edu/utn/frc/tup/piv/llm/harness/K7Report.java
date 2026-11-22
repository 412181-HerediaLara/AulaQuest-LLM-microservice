package ar.edu.utn.frc.tup.piv.llm.harness;

import ar.edu.utn.frc.tup.piv.llm.harness.HarnessSettings.Provider;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.stream.Collectors;

/** Reporte Markdown de K7: por recorrido, tabla resumen, hallazgos y el comando de la corrida real. */
final class K7Report {

  private static final int P50 = 50;
  private static final int P90 = 90;
  private static final long MILLIS = 1000;

  private K7Report() {
  }

  /**
   * Cabecera y contexto de una corrida.
   *
   * @param date fecha del reporte
   * @param settings parámetros
   * @param budgetNote resumen del peor caso por recorrido
   * @param spent llamadas gastadas en total (con las de corridas anteriores del checkpoint)
   * @param refused pedidos que el tope impidió reenviar
   * @param stop motivo del corte, o nulo si no hubo
   */
  record Header(String date, K7Settings settings, String budgetNote, long spent, long refused, String stop) { }

  /**
   * @param header cabecera
   * @param results resultados, en el orden de los recorridos
   * @return el reporte
   */
  static String render(Header header, List<K7Result> results) {
    StringBuilder out = new StringBuilder();
    K7Settings settings = header.settings();
    out.append("# K7 · Copiloto de punta a punta con ").append(settings.provider() == Provider.REAL
        ? "el modelo real" : "el proveedor FALSO").append(" (").append(header.date()).append(")\n\n");
    out.append("- Proveedor: `").append(settings.provider().name().toLowerCase(java.util.Locale.ROOT))
        .append("`, modelo `").append(settings.model()).append("`.\n");
    out.append("- Tope duro: ").append(settings.maxCalls()).append(" llamadas; gastadas: ").append(header.spent())
        .append(" (incluye los reintentos por 429 y las de corridas anteriores del checkpoint); pedidos que el"
            + " tope impidió: ").append(header.refused()).append(".\n");
    out.append("- ").append(header.budgetNote()).append(".\n");
    if (header.stop() != null) {
      out.append("- **Corte:** ").append(header.stop()).append("\n");
    }
    out.append("\n## Resumen\n\n");
    out.append(table(results)).append('\n');
    for (K7Result result : results) {
      out.append(section(result));
    }
    out.append("## Hallazgos\n\n");
    List<String> findings = findings(results, header.stop());
    if (findings.isEmpty()) {
      out.append("- Ninguno: todos los recorridos pasaron sin ediciones manuales ni casos para revisar.\n");
    }
    findings.forEach(finding -> out.append("- ").append(finding).append('\n'));
    return out.toString();
  }

  private static String table(Collection<K7Result> results) {
    StringBuilder out = new StringBuilder();
    out.append("| Recorrido | Estado | Turnos | Latencia p50 / p90 | Parche inválido | Sin parche | Ediciones manuales"
        + " | Casos (regenerados / a revisar) | Calibración | Activada | Llamadas |\n");
    out.append("|---|---|---|---|---|---|---|---|---|---|---|\n");
    long total = 0;
    for (K7Result r : results) {
      total += r.totalCalls();
      out.append("| ").append(r.id()).append(" | ").append(r.status()).append(" | ").append(r.chatTurns())
          .append(" | ").append(seconds(percentile(r.latenciesMs(), P50))).append(" / ")
          .append(seconds(percentile(r.latenciesMs(), P90))).append(" | ").append(r.invalidPatchTurns())
          .append(" | ").append(r.noPatchTurns()).append(" | ").append(r.manualEdits().size()).append(" | ")
          .append(r.cases().size()).append(" (").append(r.regeneratedCases()).append(" / ")
          .append(r.casesToReview()).append(") | ").append(r.runState().isEmpty() ? "—" : r.runState())
          .append(" | ").append(r.activated() ? "sí" : "no").append(" | ").append(r.totalCalls()).append(" |\n");
    }
    out.append("| **Total** | | | | | | | | | | **").append(total).append("** |\n");
    return out.toString();
  }

  private static String section(K7Result r) {
    StringBuilder out = new StringBuilder();
    out.append("## ").append(r.label()).append(" (`").append(r.id()).append("`)\n\n");
    out.append("- Estado: **").append(r.status()).append("**").append(r.reason().isEmpty() ? "" : " — " + r.reason())
        .append(".\n");
    out.append("- Turnos de chat: ").append(r.chatTurns()).append("; latencia p50 ")
        .append(seconds(percentile(r.latenciesMs(), P50))).append(", p90 ")
        .append(seconds(percentile(r.latenciesMs(), P90))).append(".\n");
    out.append("- Turnos con parche inválido (rescatados por el reintento o FAILED): ").append(r.invalidPatchTurns())
        .append("; sin parche: ").append(r.noPatchTurns()).append("; FAILED: ").append(r.failedTurns()).append(".\n");
    out.append("- Ediciones manuales que hicieron falta: ").append(r.manualEdits().size())
        .append(r.manualEdits().isEmpty() ? "" : " (" + String.join("; ", r.manualEdits()) + ")")
        .append("; acciones normales del docente por pantalla: ").append(r.teacherActions()).append(".\n");
    out.append("- Casos generados: ").append(r.cases().size()).append("; regenerados: ").append(r.regeneratedCases())
        .append("; marcados para revisar (más de ").append(K7Result.CaseDetail.REVIEW_POINTS).append(" puntos): ")
        .append(r.casesToReview()).append(".\n");
    for (K7Result.CaseDetail c : r.cases()) {
      out.append("  - caso ").append(c.index() + 1).append(": intentos ").append(c.attempts())
          .append(c.outsideTolerance() ? ", fuera de tolerancia" : "").append(", desvío del ensayo ")
          .append(c.maxDeviation() < 0 ? "sin ensayo" : c.maxDeviation() + " puntos")
          .append(c.toReview() ? " → a revisar" : "").append('\n');
    }
    out.append("- Calibración: ").append(r.runState().isEmpty() ? "no corrió" : r.runState())
        .append(r.verdict().isEmpty() ? "" : " — " + r.verdict()).append("; activación: ")
        .append(r.activated() ? "sí" : "no").append(".\n");
    r.checks().forEach((name, value) -> out.append("- ").append(name).append(": ").append(value).append('\n'));
    out.append("- Llamadas al proveedor: **").append(r.totalCalls()).append("** (de ellas ").append(r.rateLimited())
        .append(" respondidas con 429; reservado ").append(r.reserved()).append("); por etapa: ")
        .append(r.callsByStage().entrySet().stream().map(e -> e.getKey() + " " + e.getValue())
            .collect(Collectors.joining(", "))).append(".\n");
    out.append("- Duración: ").append(seconds(r.durationMs())).append(".\n\n");
    return out.toString();
  }

  /**
   * Lo que el reporte deja anotado como hallazgo de calidad del copiloto o de la prueba.
   *
   * @param results resultados
   * @param stop motivo del corte, o nulo
   * @return hallazgos, cada uno en una línea
   */
  static List<String> findings(List<K7Result> results, String stop) {
    List<String> out = new ArrayList<>();
    for (K7Result r : results) {
      if (!K7Result.COMPLETED.equals(r.status())) {
        out.add(r.id() + ": " + r.status() + " — " + r.reason());
      }
      if (!r.manualEdits().isEmpty()) {
        out.add(r.id() + ": hicieron falta " + r.manualEdits().size() + " ediciones manuales (hallazgo de calidad"
            + " del prompt): " + String.join("; ", r.manualEdits()));
      }
      if (r.invalidPatchTurns() > 0) {
        out.add(r.id() + ": " + r.invalidPatchTurns() + " turnos con parche inválido");
      }
      if (r.noPatchTurns() > 0) {
        out.add(r.id() + ": " + r.noPatchTurns() + " turnos sin parche donde la etapa lo esperaba");
      }
      if (r.casesToReview() > 0) {
        out.add(r.id() + ": " + r.casesToReview() + " de " + r.cases().size()
            + " casos generados se alejan más de " + K7Result.CaseDetail.REVIEW_POINTS + " puntos del objetivo");
      }
      if (!r.runState().isEmpty() && !"PASSED".equals(r.runState())) {
        out.add(r.id() + ": la calibración terminó " + r.runState() + " (" + r.verdict() + ")");
      }
      r.checks().forEach((name, value) -> {
        if (value.startsWith("FALLA")) {
          out.add(r.id() + ": " + name + " — " + value);
        }
      });
    }
    if (stop != null) {
      out.add("Corte: " + stop);
    }
    return out;
  }

  /**
   * @param values valores
   * @param percent percentil (nearest-rank)
   * @return el valor del percentil, o 0 si no hay
   */
  static long percentile(List<Long> values, int percent) {
    if (values.isEmpty()) {
      return 0;
    }
    List<Long> sorted = values.stream().sorted().toList();
    int rank = (int) Math.ceil(percent / 100.0 * sorted.size());
    return sorted.get(Math.max(0, Math.min(sorted.size() - 1, rank - 1)));
  }

  /** Casos que pide el docente guionado. */
  private static final int REQUESTED_CASES = 4;
  /** Fracción de los intentos que se estima que se regenera, para la cifra típica. */
  private static final double REGENERATION_FACTOR = 1.5;

  /**
   * La corrida real: comando exacto y cuántos recorridos entran en el tope.
   *
   * @param budget peor caso por recorrido
   * @param settings parámetros de la corrida que se reporta
   * @return sección Markdown
   */
  static String realRunSection(K7Budget budget, K7Settings settings) {
    HarnessBudget generation = budget.generation();
    long typicalGeneration = (long) Math.ceil(REQUESTED_CASES * (1 + generation.rehearsalRepetitions())
        * REGENERATION_FACTOR);
    long typical = budget.maxChatTurns() + typicalGeneration + REQUESTED_CASES
        + (long) REQUESTED_CASES * generation.calibrationRepetitions();
    long cap = K7Settings.DEFAULT_MAX_CALLS;
    return """

        ## Corrida real (la lanza el coordinador)

        Comando exacto, con `OPENCODE_API_KEY` exportada en la shell (la key no se imprime ni se guarda; el arnés la
        lee de la variable de entorno), el tope duro de %d llamadas y el checkpoint en `~/wt/cop-k7/.harness`:

        ```
        cd /home/rcoleman/wt/cop-k7
        export OPENCODE_API_KEY=...   # la de OpenCode Go
        rm -rf app/target/classes/db/migration
        ~/.local/bin/tpi-limited ./mvnw -o -pl app -am test-compile failsafe:integration-test -Dit.test='CopilotK7HarnessIT' -Dk7=true -Dk7.provider=real -Dk7.maxCalls=%d -Dk7.checkpoint=$PWD/.harness/k7-checkpoint.json -Dk7.reportDir=$PWD/.harness -Dfailsafe.failIfNoSpecifiedTests=false -Djacoco.skip=true
        ```

        Reanudar es volver a lanzar el mismo comando: los recorridos terminados no se repiten y el tope cuenta lo ya
        gastado. El reporte queda en `.harness/k7-<fecha>.md` (con el proveedor falso, `k7-<fecha>-fake.md`).

        Estimación de llamadas (con las propiedades de producción: %d regeneraciones, %d ensayo(s) por intento, %d
        repeticiones de calibración):

        - Peor caso reservado por recorrido: **%d**, con %d turnos de chat, la generación de %d casos con todas sus
          regeneraciones, el ensayo explícito y la calibración, más 20 %% de margen para los 429.
        - Típico por recorrido: unas **%d** (%d de chat, %d de generación con regeneraciones, %d de ensayo y %d de
          calibración).
        - Entran seguro en %d llamadas: **%d** recorridos si cada uno gastara su reserva entera (el arnés reserva el
          peor caso contra lo que realmente se gastó, no contra la suma de reservas). Con el gasto típico entran los
          **4** (unas %d llamadas).
        - Si un recorrido no entra, no se empieza y el reporte lo marca; el proxy contador no reenvía ningún pedido
          pasado el tope, así que 400 es un máximo absoluto.
        """.formatted(cap, cap, generation.maxRegenerations(), generation.rehearsalRepetitions(),
        generation.calibrationRepetitions(), budget.journeyReserve(), budget.maxChatTurns(), generation.cases(),
        typical, budget.maxChatTurns(), typicalGeneration, REQUESTED_CASES,
        (long) REQUESTED_CASES * generation.calibrationRepetitions(), cap, budget.safeJourneys(cap), 4 * typical);
  }

  private static String seconds(long millis) {
    return String.format(java.util.Locale.ROOT, "%.1f s", millis / (double) MILLIS);
  }
}
