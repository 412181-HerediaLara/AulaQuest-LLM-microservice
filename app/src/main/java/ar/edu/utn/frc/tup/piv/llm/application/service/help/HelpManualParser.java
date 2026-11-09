package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpBlockType;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpPdfExtractionException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Lee el texto de un manual: grupo, funcionalidad y cinco apartados.
 */
@Component
public class HelpManualParser {

  /** Encabezado de funcionalidad, ej. "12.2 Configurar umbrales". */
  private static final Pattern FEATURE = Pattern.compile("^(\\d{1,3})\\.(\\d{1,3})\\s+(\\S.*)$");

  /** Encabezado numerado: un apartado ("3. Procedimiento") o un grupo. */
  private static final Pattern NUMBERED = Pattern.compile("^(\\d{1,3})\\.\\s+(\\S.*)$");

  /** Línea que solo es un número de página. */
  private static final Pattern PAGE_NUMBER = Pattern.compile("^(?i:p[áa]gina\\s+)?\\d+(\\s*/\\s*\\d+)?$");

  /** Grupo de la expresión que captura el título de la funcionalidad. */
  private static final int TITLE_GROUP = 3;

  /** Páginas mínimas para detectar encabezados y pies repetidos. */
  private static final int MIN_PAGES_FOR_EDGES = 3;

  /** Fracción de páginas en que se repite una primera o última línea. */
  private static final double EDGE_SHARE = 0.6;

  /**
   * Línea de texto con su página de origen.
   *
   * @param page número de página
   * @param text texto de la línea
   */
  private record Line(int page, String text) {
  }

  /** Funcionalidad en construcción. */
  private static final class Draft {
    /** Número del grupo. */
    private final int groupNumber;
    /** Título del grupo. */
    private final String groupTitle;
    /** Clave de la funcionalidad. */
    private final String featureNumber;
    /** Título de la funcionalidad. */
    private final String featureTitle;
    /** Página donde empieza. */
    private final int page;
    /** Líneas por apartado. */
    private final Map<HelpBlockType, List<String>> lines = new EnumMap<>(HelpBlockType.class);

    Draft(int groupNumberParam, String groupTitleParam, String numberParam, String titleParam, int pageParam) {
      this.groupNumber = groupNumberParam;
      this.groupTitle = groupTitleParam;
      this.featureNumber = numberParam;
      this.featureTitle = titleParam;
      this.page = pageParam;
    }
  }

  /** Estado del recorrido de las líneas. */
  private static final class State {
    /** Funcionalidades leídas, en orden. */
    private final List<Draft> drafts = new ArrayList<>();
    /** Títulos de grupo vistos. */
    private final Map<Integer, String> groupTitles = new HashMap<>();
    /** Funcionalidad abierta. */
    private Optional<Draft> current = Optional.empty();
    /** Apartado abierto. */
    private Optional<HelpBlockType> block = Optional.empty();
  }

  /** Constructor sin estado. */
  HelpManualParser() {
    // Sin colaboradores: el armado de apartados es estático.
  }

  /**
   * Convierte las páginas extraídas en funcionalidades con sus apartados.
   *
   * @param pages páginas del PDF
   * @return funcionalidades en orden; vacío si no sigue la estructura
   * @throws HelpPdfExtractionException si una clave se repite
   */
  public List<HelpParsedFeature> parse(List<HelpExtractedPage> pages) {
    List<Line> lines = toLines(pages);
    State state = new State();
    for (int i = 0; i < lines.size(); i++) {
      consume(state, lines, i);
    }
    List<HelpParsedFeature> features = state.drafts.stream().map(this::finish)
        .filter(f -> !f.blocks().isEmpty()).toList();
    rejectDuplicates(features);
    return features;
  }

  // Un apartado abre si su número es el suyo (1 a 5) y avanza sobre el abierto.
  // Un paso "3. Resultado de..." dentro de Procedimiento no lo corta.
  private static boolean isNextHeading(State state, HelpBlockType type, String number) {
    int position = type.ordinal() + 1;
    return number.equals(String.valueOf(position))
        && state.block.map(open -> position > open.ordinal() + 1).orElse(true);
  }

  private void consume(State state, List<Line> lines, int index) {
    Line line = lines.get(index);
    Matcher feature = FEATURE.matcher(line.text());
    Matcher numbered = NUMBERED.matcher(line.text());
    Optional<HelpBlockType> heading = numbered.matches()
        ? HelpBlockType.fromHeading(numbered.group(2)).filter(type -> isNextHeading(state, type, numbered.group(1)))
        : Optional.empty();
    if (state.current.isPresent() && heading.isPresent()) {
      state.block = heading;
      state.current.get().lines.computeIfAbsent(heading.get(), key -> new ArrayList<>());
    } else if (feature.matches()) {
      openFeature(state, feature, line.page());
    } else if (numbered.matches() && !inProcedure(state) && opensGroup(lines, index, numbered)) {
      state.groupTitles.put(Integer.parseInt(numbered.group(1)), numbered.group(2).trim());
      state.current = Optional.empty();
      state.block = Optional.empty();
    } else if (state.current.isPresent() && state.block.isPresent()) {
      state.current.get().lines.get(state.block.get()).add(line.text());
    }
  }

  private void openFeature(State state, Matcher feature, int page) {
    int group = Integer.parseInt(feature.group(1));
    String groupTitle = state.groupTitles.getOrDefault(group, "Área " + group);
    Draft draft = new Draft(
        group, groupTitle, group + "." + feature.group(2), feature.group(TITLE_GROUP).trim(), page);
    state.drafts.add(draft);
    state.current = Optional.of(draft);
    state.block = Optional.empty();
  }

  private boolean inProcedure(State state) {
    return state.block.filter(type -> type == HelpBlockType.PROCEDIMIENTO).isPresent();
  }

  // Un grupo lo sigue una funcionalidad del mismo grupo ("13." y "13.1 ...").
  private boolean opensGroup(List<Line> lines, int index, Matcher numbered) {
    if (index + 1 >= lines.size()) {
      return false;
    }
    Matcher next = FEATURE.matcher(lines.get(index + 1).text());
    return next.matches() && next.group(1).equals(numbered.group(1));
  }

  private void rejectDuplicates(List<HelpParsedFeature> features) {
    Set<String> seen = new HashSet<>();
    for (HelpParsedFeature feature : features) {
      if (!seen.add(feature.featureNumber())) {
        throw new HelpPdfExtractionException(
            "La funcionalidad " + feature.featureNumber() + " aparece más de una vez en el manual."
                + " Cada número de funcionalidad debe ser único dentro del manual.");
      }
    }
  }

  private HelpParsedFeature finish(Draft draft) {
    Map<HelpBlockType, String> blocks = new EnumMap<>(HelpBlockType.class);
    draft.lines.forEach((type, lines) -> {
      String text = HelpBlockRenderer.render(type, lines);
      if (!text.isBlank()) {
        blocks.put(type, text);
      }
    });
    return new HelpParsedFeature(
        draft.groupNumber, draft.groupTitle, draft.featureNumber, draft.featureTitle, draft.page, blocks);
  }

  private List<Line> toLines(List<HelpExtractedPage> pages) {
    List<List<Line>> perPage = pages.stream().map(this::pageLines).filter(l -> !l.isEmpty()).toList();
    Set<String> repeated = repeatedEdges(perPage);
    return perPage.stream().flatMap(lines -> withoutEdges(lines, repeated).stream()).toList();
  }

  private List<Line> pageLines(HelpExtractedPage page) {
    if (page.text() == null) {
      return List.of();
    }
    return Arrays.stream(page.text().split("\\R"))
        .map(String::strip)
        .filter(text -> !text.isEmpty() && !PAGE_NUMBER.matcher(text).matches())
        .map(text -> new Line(page.pageNumber(), text))
        .toList();
  }

  // Quita la primera y la última línea de una página si son encabezado o pie.
  private List<Line> withoutEdges(List<Line> lines, Set<String> repeated) {
    List<Line> kept = new ArrayList<>(lines);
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
  private Set<String> repeatedEdges(List<List<Line>> perPage) {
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
  private String shape(String text) {
    return text.replaceAll("\\d+", "#");
  }
}
