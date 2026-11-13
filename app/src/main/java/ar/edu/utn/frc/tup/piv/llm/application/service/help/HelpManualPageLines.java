package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Limpia el texto de las páginas: números, índice, encabezados y pies. */
final class HelpManualPageLines {

  /** Línea que solo es un número de página. */
  private static final Pattern PAGE_NUMBER = Pattern.compile("^(?i:p[áa]gina\\s+)?\\d+(\\s*/\\s*\\d+)?$");

  /** Línea de índice: puntos de relleno y página, o un hueco y la página. */
  private static final Pattern TOC_LINE = Pattern.compile(".*(?:(?:[.…·]{3,}|…)\\s*|\\s{2,})\\d{1,4}$");

  /** Caracteres invisibles que algunos PDF dejan pegados a viñetas y números. */
  private static final Pattern INVISIBLE = Pattern.compile("[\\u200B-\\u200D\\u2060\\uFEFF]");

  /** Viñeta al inicio de una línea. */
  private static final Pattern BULLET = Pattern.compile("^[●○■□▪▫•◦‣◆◇]+\\s*");

  /** Páginas mínimas para detectar encabezados y pies repetidos. */
  private static final int MIN_PAGES_FOR_EDGES = 3;

  /** Fracción de páginas en que se repite una primera o última línea. */
  private static final double EDGE_SHARE = 0.6;

  private HelpManualPageLines() {
    // Utilidad estática.
  }

  static List<HelpManualLine> of(List<HelpExtractedPage> pages) {
    List<List<HelpManualLine>> perPage = pages.stream().map(HelpManualPageLines::pageLines)
        .filter(l -> !l.isEmpty()).toList();
    Set<String> repeated = repeatedEdges(perPage);
    return perPage.stream().flatMap(lines -> withoutEdges(lines, repeated).stream()).toList();
  }

  private static List<HelpManualLine> pageLines(HelpExtractedPage page) {
    if (page.text() == null) {
      return List.of();
    }
    return Arrays.stream(page.text().split("\\R"))
        .map(HelpManualPageLines::clean)
        .filter(text -> !text.isEmpty() && !PAGE_NUMBER.matcher(text).matches()
            && !(HelpManualWalker.FEATURE.matcher(text).matches() && TOC_LINE.matcher(text).matches()))
        .map(text -> new HelpManualLine(page.pageNumber(), text))
        .toList();
  }

  // Sin invisibles ni viñetas, un paso numerado y una etiqueta del manual
  // se reconocen como tales.
  private static String clean(String raw) {
    String visible = INVISIBLE.matcher(raw).replaceAll("").strip();
    return BULLET.matcher(visible).replaceFirst("").strip();
  }

  // Quita la primera y la última línea de una página si son encabezado o pie.
  private static List<HelpManualLine> withoutEdges(List<HelpManualLine> lines, Set<String> repeated) {
    List<HelpManualLine> kept = new ArrayList<>(lines);
    int last = lines.size() - 1;
    if (repeated.contains(shape(lines.get(last).text()))) {
      kept.remove(last);
    }
    if (last > 0 && repeated.contains(shape(lines.get(0).text()))) {
      kept.remove(0);
    }
    return kept;
  }

  // Primeras y últimas líneas repetidas en la mayoría de las páginas.
  private static Set<String> repeatedEdges(List<List<HelpManualLine>> perPage) {
    Set<String> repeated = new HashSet<>();
    if (perPage.size() < MIN_PAGES_FOR_EDGES) {
      return repeated;
    }
    Map<String, Integer> counts = new HashMap<>();
    perPage.forEach(lines -> {
      Set<String> edges = new HashSet<>();
      edges.add(shape(lines.get(0).text()));
      edges.add(shape(lines.get(lines.size() - 1).text()));
      edges.forEach(edge -> counts.merge(edge, 1, Integer::sum));
    });
    int needed = Math.max(MIN_PAGES_FOR_EDGES, (int) Math.ceil(perPage.size() * EDGE_SHARE));
    counts.forEach((edge, count) -> {
      if (count >= needed) {
        repeated.add(edge);
      }
    });
    return repeated;
  }

  // Línea sin dígitos: "Página 3" y "Página 4" son la misma.
  private static String shape(String text) {
    return text.replaceAll("\\d+", "#");
  }
}
