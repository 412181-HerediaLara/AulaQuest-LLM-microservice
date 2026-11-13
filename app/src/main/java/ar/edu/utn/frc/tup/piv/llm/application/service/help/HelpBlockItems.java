package ar.edu.utn.frc.tup.piv.llm.application.service.help;

import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpBlockType;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Parte el texto de un apartado (como lo deja HelpBlockRenderer) en ítems.
 * Solo reconoce etiquetas de una lista cerrada y la regla de los errores:
 * otro prefijo antes de dos puntos (una hora, un campo entre «») es texto.
 */
final class HelpBlockItems {

  /** Etiquetas que un manual usa al inicio de una línea. */
  static final List<String> KNOWN_LABELS = List.of(
      "Propósito y Concepto",
      "Condiciones Previas",
      "Reglas y Límites Operativos",
      "Fórmulas o Criterios de Cálculo",
      "Respuesta Visual Inmediata",
      "Transición de Estados",
      "Ruta de Navegación Exacta",
      "Límites de Capacidad",
      "Reversibilidad",
      "Resolución de Errores Frecuentes");

  /** Etiquetas normalizadas (sin tildes ni mayúsculas). */
  private static final Set<String> NORMALIZED_LABELS =
      KNOWN_LABELS.stream().map(HelpText::normalize)
          .collect(Collectors.toUnmodifiableSet());

  /** Etiqueta del propósito, normalizada. */
  private static final String PURPOSE_LABEL =
      HelpText.normalize("Propósito y Concepto");

  /** Etiqueta de la ruta, normalizada. */
  private static final String ROUTE_LABEL =
      HelpText.normalize("Ruta de Navegación Exacta");

  /** Paso numerado de un procedimiento. */
  private static final Pattern STEP = Pattern.compile("^\\d+\\.\\s+(.*)$");

  /** Error con su mensaje entre comillas angulares. */
  private static final Pattern ERROR_LINE =
      Pattern.compile("^«([^»]+)»:\\s*(.*)$");

  /** Referencia con una o varias guías: "ver 12.2", "ver 12.23 y 12.24". */
  private static final Pattern REFERENCE = Pattern.compile(
      "(?i)\\bver\\s+(\\d{1,3}\\.\\d{1,3}"
          + "(?:\\s*(?:,|y)\\s*\\d{1,3}\\.\\d{1,3})*)");

  /** Número de funcionalidad. */
  private static final Pattern FEATURE_NUMBER =
      Pattern.compile("\\d{1,3}\\.\\d{1,3}");

  /** Sangría de los sub-ítems de un paso. */
  private static final String SUB_ITEM = "   - ";

  /** Separador de los tramos de una ruta. */
  private static final String ROUTE_SEPARATOR = "›";

  private HelpBlockItems() {
    // Utilitaria sin estado.
  }

  /**
   * @param type apartado
   * @param content texto del apartado
   * @return ítems en el orden del manual
   */
  static List<HelpItem> parse(HelpBlockType type, String content) {
    List<String> lines = content == null ? List.of()
        : content.lines().filter(line -> !line.isBlank()).toList();
    if (type == HelpBlockType.PROCEDIMIENTO) {
      Steps steps = new Steps();
      lines.forEach(steps::accept);
      return steps.result();
    }
    Labeled labeled = new Labeled(type);
    lines.forEach(line -> labeled.accept(line.strip()));
    return labeled.result();
  }

  /**
   * Propósito: el ítem «Propósito y Concepto» o la primera oración.
   *
   * @param type apartado del texto
   * @param content texto del apartado
   * @return propósito; vacío si no hay texto
   */
  static String purpose(HelpBlockType type, String content) {
    List<HelpItem> items = parse(type, content);
    return items.stream().filter(HelpBlockItems::isPurpose)
        .map(HelpBlockItems::text).findFirst()
        .orElseGet(() -> items.isEmpty() ? ""
            : firstSentence(items.get(0).text()));
  }

  /**
   * @param items ítems de un apartado
   * @return los mismos ítems sin «Propósito y Concepto»
   */
  static List<HelpItem> withoutPurpose(List<HelpItem> items) {
    return items.stream().filter(item -> !isPurpose(item)).toList();
  }

  /**
   * @param items ítems del apartado de ubicación
   * @return tramos de la ruta sin espacios sobrantes; vacío si no hay
   */
  static List<String> location(List<HelpItem> items) {
    String route = items.stream().filter(HelpBlockItems::isRoute)
        .map(HelpBlockItems::text).findFirst()
        .orElseGet(() -> items.stream().map(HelpItem::text)
            .filter(text -> !text.isBlank()).findFirst().orElse(""));
    String clean = route.strip().replaceAll("[:.]$", "").strip();
    return Arrays.stream(clean.split(ROUTE_SEPARATOR)).map(String::strip)
        .filter(part -> !part.isEmpty()).toList();
  }

  /**
   * @param contents textos de los apartados de una funcionalidad
   * @return números citados con «ver N.M», sin repetir y en orden
   */
  static Set<String> referencedNumbers(List<String> contents) {
    Set<String> numbers = new LinkedHashSet<>();
    contents.forEach(content -> {
      Matcher reference = REFERENCE.matcher(content);
      while (reference.find()) {
        Matcher number = FEATURE_NUMBER.matcher(reference.group(1));
        while (number.find()) {
          numbers.add(number.group());
        }
      }
    });
    return numbers;
  }

  /**
   * @param label etiqueta de un ítem
   * @return true si es una de las etiquetas fijas que usan los manuales
   */
  static boolean isKnownLabel(String label) {
    return NORMALIZED_LABELS.contains(HelpText.normalize(label));
  }

  private static String text(HelpItem item) {
    return item.text().isBlank()
        ? item.children().stream().map(HelpBlockItems::text).collect(Collectors.joining(" ")) : item.text();
  }

  private static boolean isPurpose(HelpItem item) {
    return item.label() != null
        && PURPOSE_LABEL.equals(HelpText.normalize(item.label()));
  }

  private static boolean isRoute(HelpItem item) {
    return item.label() != null
        && ROUTE_LABEL.equals(HelpText.normalize(item.label()));
  }

  private static String firstSentence(String text) {
    int end = text.indexOf(". ");
    return end < 0 ? text : text.substring(0, end + 1);
  }

  private static Optional<HelpItem> knownLabel(String line) {
    int colon = line.indexOf(':');
    if (colon <= 0 || !NORMALIZED_LABELS
        .contains(HelpText.normalize(line.substring(0, colon)))) {
      return Optional.empty();
    }
    return Optional.of(new HelpItem(line.substring(0, colon).strip(),
        line.substring(colon + 1).strip(), List.of()));
  }

  private static HelpItem plainOrError(HelpBlockType type, String line) {
    if (type == HelpBlockType.ERRORES) {
      Matcher error = ERROR_LINE.matcher(line);
      if (error.matches()) {
        return new HelpItem(error.group(1).strip(),
            error.group(2).strip(), List.of());
      }
    }
    return HelpItem.plain(line);
  }

  /** Apartados con etiquetas: una etiqueta sin texto abre una lista. */
  private static final class Labeled {

    /** Apartado que se lee. */
    private final HelpBlockType type;

    /** Ítems ya cerrados. */
    private final List<HelpItem> items = new ArrayList<>();

    /** Etiqueta que tiene una lista abierta. */
    private Optional<HelpItem> open = Optional.empty();

    /** Líneas de la lista abierta. */
    private final List<HelpItem> openChildren = new ArrayList<>();

    Labeled(HelpBlockType typeParam) {
      this.type = typeParam;
    }

    void accept(String line) {
      Optional<HelpItem> known = knownLabel(line);
      if (known.isPresent()) {
        close();
        begin(known.get());
      } else if (open.isPresent()) {
        openChildren.add(plainOrError(type, line));
      } else {
        items.add(plainOrError(type, line));
      }
    }

    List<HelpItem> result() {
      close();
      return items;
    }

    private void begin(HelpItem head) {
      if (head.text().isEmpty() || head.text().endsWith(":")) {
        open = Optional.of(head);
      } else {
        items.add(head);
      }
    }

    private void close() {
      open.ifPresent(head -> items.add(
          new HelpItem(head.label(), head.text(),
              List.copyOf(openChildren))));
      open = Optional.empty();
      openChildren.clear();
    }
  }

  /** Procedimiento: pasos, sub-ítems y subtítulos que agrupan pasos. */
  private static final class Steps {

    /** Ítems de primer nivel. */
    private final List<HelpItem> top = new ArrayList<>();

    /** Donde van los pasos: el nivel superior o un subtítulo. */
    private List<HelpItem> target = top;

    /** Subtítulo abierto. */
    private Optional<String> heading = Optional.empty();

    /** Texto del paso abierto. */
    private Optional<String> step = Optional.empty();

    /** Sub-ítems del paso abierto. */
    private final List<HelpItem> subItems = new ArrayList<>();

    void accept(String line) {
      Matcher numbered = STEP.matcher(line.strip());
      boolean indented = line.startsWith(SUB_ITEM);
      String sub = indented
          ? line.substring(SUB_ITEM.length()).strip() : "";
      if (indented && step.isPresent()) {
        subItems.add(HelpItem.plain(sub));
      } else if (indented) {
        target.add(HelpItem.plain(sub));
      } else if (numbered.matches()) {
        closeStep();
        step = Optional.of(numbered.group(1).strip());
      } else {
        closeStep();
        closeHeading();
        heading = Optional.of(line.strip());
        target = new ArrayList<>();
      }
    }

    List<HelpItem> result() {
      closeStep();
      closeHeading();
      return top;
    }

    private void closeStep() {
      step.ifPresent(text -> target.add(new HelpItem(null, text, List.copyOf(subItems))));
      step = Optional.empty();
      subItems.clear();
    }

    private void closeHeading() {
      heading.ifPresent(text -> top.add(new HelpItem(text, "", List.copyOf(target))));
      heading = Optional.empty();
      target = top;
    }
  }
}
