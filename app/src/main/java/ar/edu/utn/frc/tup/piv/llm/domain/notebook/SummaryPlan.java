package ar.edu.utn.frc.tup.piv.llm.domain.notebook;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// Plan de un resumen del cuaderno (SDD 22): cómo se va a armar el PDF, sección
// por sección. Lo propone el profesor en cada versión del resumen y el alumno
// lo retoca a mano. Sus textos salen de palabras del alumno: son datos, nunca
// instrucciones, y se acotan acá.
// - title: título del resumen
// - goal: para qué lo quiere el alumno, o vacío
// - level: nivel del resumen
// - sections: secciones, en el orden del PDF
// - emphasis: en qué enfocarse en todo el documento
// - exclude: qué dejar afuera
public record SummaryPlan(String title, String goal, Level level, List<Section> sections, List<String> emphasis,
    List<String> exclude) {
  /** Largo mínimo del título. */
  public static final int MIN_TITLE_CHARS = 3;
  /** Largo máximo de un título (del plan o de una sección). */
  public static final int MAX_TITLE_CHARS = 120;
  /** Largo máximo del objetivo y del foco de una sección. */
  public static final int MAX_TEXT_CHARS = 300;
  /** Secciones máximas de un plan. */
  public static final int MAX_SECTIONS = 10;
  /** Énfasis o exclusiones máximas. */
  public static final int MAX_ITEMS = 5;
  /** Largo máximo de un énfasis o una exclusión. */
  public static final int MAX_ITEM_CHARS = 120;

  /** Subtítulos Markdown de segundo o tercer nivel. */
  private static final Pattern SUBHEADING = Pattern.compile("^#{2,3}\\s+(.+)$");
  /** Control y separadores que no entran en un texto del plan. */
  private static final Pattern CONTROL = Pattern.compile("[\\p{Cntrl}&&[^\\n]]");

  /** Nivel del resumen. */
  public enum Level {
    /** Vocabulario simple. */
    BASIC,
    /** El de siempre. */
    INTERMEDIATE,
    /** Más técnico, siempre con lo que dicen las fuentes. */
    ADVANCED;

    /** @param value valor del contrato, en minúsculas
     * @return el nivel, o vacío si no es del catálogo */
    public static Optional<Level> of(String value) {
      return parse(Level.class, value);
    }

    /** @return el valor del contrato */
    public String wire() {
      return name().toLowerCase(Locale.ROOT);
    }
  }

  /** Cuánto se desarrolla una sección. */
  public enum Depth {
    /** Breve. */
    BRIEF(1),
    /** Normal. */
    NORMAL(2),
    /** Profundo. */
    DEEP(3);

    /** Peso en el reparto de palabras. */
    private final int rank;

    Depth(int weightParam) {
      this.rank = weightParam;
    }

    /** @return peso en el reparto de palabras */
    public int weight() {
      return rank;
    }

    /** @param value valor del contrato, en minúsculas
     * @return la profundidad, o vacío si no es del catálogo */
    public static Optional<Depth> of(String value) {
      return parse(Depth.class, value);
    }

    /** @return el valor del contrato */
    public String wire() {
      return name().toLowerCase(Locale.ROOT);
    }
  }

  // Una sección del plan.
  // - id: identificador estable entre versiones (lo pone el servidor)
  // - title: título de la sección
  // - focus: qué explicar o enfatizar, o vacío
  // - depth: cuánto se desarrolla
  // - examples: si lleva ejemplos
  // - uncovered: si las fuentes no traen material sobre ella
  public record Section(String id, String title, String focus, Depth depth, boolean examples, boolean uncovered) {
    /** Acota los textos y exige título. */
    public Section {
      id = stableId(id);
      title = requireText(title, MAX_TITLE_CHARS, "title");
      focus = clip(focus, MAX_TEXT_CHARS);
      depth = Objects.requireNonNullElse(depth, Depth.NORMAL);
    }

    /** @param newId identificador estable
     * @return la misma sección con ese identificador */
    public Section withId(String newId) {
      return new Section(newId, title, focus, depth, examples, uncovered);
    }

    /** @param value si las fuentes no traen material
     * @return la misma sección con esa marca */
    public Section withUncovered(boolean value) {
      return new Section(id, title, focus, depth, examples, value);
    }
  }

  /** Valida el plan: título, de una a diez secciones y listas acotadas. */
  public SummaryPlan {
    title = requireText(title, MAX_TITLE_CHARS, "title");
    if (title.length() < MIN_TITLE_CHARS) {
      throw new IllegalArgumentException("title: muy corto");
    }
    goal = clip(goal, MAX_TEXT_CHARS);
    level = Objects.requireNonNullElse(level, Level.INTERMEDIATE);
    sections = List.copyOf(Objects.requireNonNullElse(sections, List.of()));
    if (sections.isEmpty() || sections.size() > MAX_SECTIONS) {
      throw new IllegalArgumentException("sections: de 1 a " + MAX_SECTIONS);
    }
    emphasis = items(emphasis);
    exclude = items(exclude);
  }

  // Los ids de las secciones que siguen (mismo título) se conservan; las nuevas
  // reciben s1, s2… sin repetir ninguno ya usado.
  /** @param previous plan de la versión anterior, si lo hay
   * @return el mismo plan con ids estables */
  public SummaryPlan withStableIds(Optional<SummaryPlan> previous) {
    List<Section> before = previous.map(SummaryPlan::sections).orElse(List.of());
    Set<String> used = new LinkedHashSet<>();
    List<Section> result = new ArrayList<>(sections.size());
    for (Section section : sections) {
      String id = section.id() != null && !used.contains(section.id()) && hasId(before, section.id())
          ? section.id() : idByTitle(before, section.title(), used);
      if (id != null) {
        used.add(id);
      }
      result.add(section.withId(id));
    }
    int next = 1;
    for (int i = 0; i < result.size(); i++) {
      if (result.get(i).id() == null) {
        while (used.contains("s" + next) || hasId(before, "s" + next)) {
          next++;
        }
        used.add("s" + next);
        result.set(i, result.get(i).withId("s" + next));
      }
    }
    return new SummaryPlan(title, goal, level, result, emphasis, exclude);
  }

  /** @return la cantidad de secciones sin material */
  public long uncoveredCount() {
    return sections.stream().filter(Section::uncovered).count();
  }

  /** Plan de respaldo cuando el modelo no devolvió uno válido: una sección por
   * subtítulo.
   * @param markdown texto del resumen
   * @return el plan, o vacío si el resumen no tiene subtítulos */
  public static Optional<SummaryPlan> fromHeadings(String markdown) {
    if (markdown == null) {
      return Optional.empty();
    }
    List<Section> found = new ArrayList<>();
    for (String line : markdown.lines().map(String::strip).toList()) {
      Matcher matcher = SUBHEADING.matcher(line);
      if (matcher.matches() && found.size() < MAX_SECTIONS) {
        String heading = matcher.group(1).replaceAll("[*_`#]", "").strip();
        if (!heading.isEmpty()) {
          found.add(new Section(null, heading, "", Depth.NORMAL, false, false));
        }
      }
    }
    String title = NotebookSummary.title(markdown);
    // El título del resumen suele ser el primer ## y no es una sección.
    if (!found.isEmpty() && found.get(0).title().equalsIgnoreCase(title)) {
      found.remove(0);
    }
    if (found.isEmpty() || title.length() < MIN_TITLE_CHARS) {
      return Optional.empty();
    }
    return Optional.of(new SummaryPlan(title, "", Level.INTERMEDIATE, found, List.of(), List.of())
        .withStableIds(Optional.empty()));
  }

  private static boolean hasId(List<Section> sections, String id) {
    return sections.stream().anyMatch(section -> id.equals(section.id()));
  }

  private static String idByTitle(List<Section> before, String title, Set<String> used) {
    return before.stream().filter(section -> section.title().equalsIgnoreCase(title))
        .map(Section::id).filter(id -> id != null && !used.contains(id)).findFirst().orElse(null);
  }

  private static List<String> items(List<String> values) {
    if (values == null) {
      return List.of();
    }
    var clean = new LinkedHashSet<String>();
    for (String value : values) {
      String item = clip(value, MAX_ITEM_CHARS);
      if (!item.isEmpty() && clean.size() < MAX_ITEMS) {
        clean.add(item);
      }
    }
    return List.copyOf(clean);
  }

  // Un id en blanco es como no tenerlo: lo pone el servidor.
  private static String stableId(String id) {
    return id == null || id.isBlank() ? null : id.strip();
  }

  private static String requireText(String value, int max, String field) {
    String text = clip(value, max);
    if (text.isEmpty()) {
      throw new IllegalArgumentException(field + ": obligatorio");
    }
    return text;
  }

  private static String clip(String value, int max) {
    if (value == null) {
      return "";
    }
    String text = CONTROL.matcher(value).replaceAll(" ").replace('\n', ' ').replaceAll("\\s{2,}", " ").strip();
    return text.length() > max ? text.substring(0, max).strip() : text;
  }

  private static <E extends Enum<E>> Optional<E> parse(Class<E> type, String value) {
    if (value == null || value.isBlank()) {
      return Optional.empty();
    }
    try {
      return Optional.of(Enum.valueOf(type, value.strip().toUpperCase(Locale.ROOT)));
    } catch (IllegalArgumentException unknown) {
      return Optional.empty();
    }
  }
}
