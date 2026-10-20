package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/** Oculta rachas de líneas de código consecutivas fuera de bloques Markdown. */
final class CodeRunHider {

  private CodeRunHider() { }

  /** Oculta las rachas de líneas de código si alcanzan el mínimo indicado.
   * @param text texto a procesar
   * @param minRun mínimo de líneas consecutivas para considerar racha
   * @param marker marcador para ocultar
   * @param isCodeLine predicado para detectar si una línea es código
   * @return texto con rachas ocultas */
  static String hideCodeRuns(
      String text, int minRun, String marker, Predicate<String> isCodeLine) {
    List<String> out = new ArrayList<>();
    List<String> run = new ArrayList<>();
    int codeCount = 0;
    boolean hidden = false;
    for (String line : text.split("\\R", -1)) {
      if (isCodeLine.test(line)) {
        run.add(line);
        codeCount++;
      } else if (line.isBlank() && !run.isEmpty()) {
        run.add(line);
      } else {
        hidden |= flushRun(run, codeCount, minRun, out, marker);
        codeCount = 0;
        out.add(line);
      }
    }
    hidden |= flushRun(run, codeCount, minRun, out, marker);
    return hidden ? String.join("\n", out) : text;
  }

  private static boolean flushRun(
      List<String> run, int codeCount, int minRun, List<String> out, String marker) {
    boolean hide = codeCount > 0 && codeCount >= minRun;
    if (hide) {
      int lastCode = run.size() - 1;
      while (run.get(lastCode).isBlank()) {
        lastCode--;
      }
      out.add(marker);
      out.addAll(run.subList(lastCode + 1, run.size()));
    } else {
      out.addAll(run);
    }
    run.clear();
    return hide;
  }
}
