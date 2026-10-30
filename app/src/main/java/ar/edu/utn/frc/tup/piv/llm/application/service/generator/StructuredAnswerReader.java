package ar.edu.utn.frc.tup.piv.llm.application.service.generator;

import ar.edu.utn.frc.tup.piv.llm.domain.generator.GeneratorLimits;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.QuestionAnswer;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Lee las respuestas de emparejar, ordenar y completar. Las formas siguen
 * las del banco de Tema 04; cada error se suma a la lista para guiar la
 * regeneración, igual que en {@link QuestionJsonReader}.
 */
final class StructuredAnswerReader {

  /** Marcador de un hueco; el mismo que usa el banco de Tema 04. */
  static final String GAP_MARKER = "___";

  /** Pares mínimos de emparejar. */
  static final int MIN_PAIRS = 2;

  /** Elementos mínimos de ordenar. */
  static final int MIN_ORDERED_ITEMS = 3;

  /** Elementos máximos de emparejar u ordenar. */
  static final int MAX_LIST_ITEMS = 8;

  /** Opciones mínimas de cada hueco. */
  static final int MIN_GAP_OPTIONS = 2;

  /** Huecos máximos de completar. */
  static final int MAX_GAPS = 5;

  /** Límites de cada pregunta. */
  private final GeneratorLimits.QuestionLimits limits;

  /** @param limitsParam límites configurados de cada pregunta */
  StructuredAnswerReader(GeneratorLimits.QuestionLimits limitsParam) {
    this.limits = limitsParam;
  }

  /** @param root respuesta del modelo
   * @param errors errores acumulados
   * @return los pares leídos, válidos o no */
  QuestionAnswer readMatching(JsonNode root, List<String> errors) {
    List<QuestionAnswer.Pair> pairs = new ArrayList<>();
    root.path("pairs").forEach(
        pair -> pairs.add(new QuestionAnswer.Pair(text(pair, "left"), text(pair, "right"))));
    if (pairs.size() < MIN_PAIRS || pairs.size() > MAX_LIST_ITEMS) {
      errors.add("pairs debe tener entre %d y %d pares".formatted(MIN_PAIRS, MAX_LIST_ITEMS));
    }
    List<String> lefts = new ArrayList<>();
    List<String> rights = new ArrayList<>();
    for (QuestionAnswer.Pair pair : pairs) {
      checkItem(pair.left(), "cada left", errors);
      checkItem(pair.right(), "cada right", errors);
      lefts.add(pair.left());
      rights.add(pair.right());
    }
    if (hasRepeated(lefts) || hasRepeated(rights)) {
      errors.add("los elementos de cada lado de pairs deben ser distintos entre sí");
    }
    return new QuestionAnswer.Matching(pairs);
  }

  /** @param root respuesta del modelo
   * @param errors errores acumulados
   * @return los elementos leídos, válidos o no */
  QuestionAnswer readOrdering(JsonNode root, List<String> errors) {
    List<String> items = textList(root.path("orderedItems"));
    if (items.size() < MIN_ORDERED_ITEMS || items.size() > MAX_LIST_ITEMS) {
      errors.add(
          "orderedItems debe tener entre %d y %d elementos".formatted(MIN_ORDERED_ITEMS, MAX_LIST_ITEMS));
    }
    items.forEach(item -> checkItem(item, "cada elemento de orderedItems", errors));
    if (hasRepeated(items)) {
      errors.add("los elementos de orderedItems deben ser distintos entre sí");
    }
    return new QuestionAnswer.Ordering(items);
  }

  /** @param root respuesta del modelo
   * @param errors errores acumulados
   * @return el texto y los huecos leídos, válidos o no */
  QuestionAnswer readMissingWord(JsonNode root, List<String> errors) {
    String gapText = text(root, "text");
    // El texto de completar cumple el papel del enunciado: usa sus mismos
    // límites.
    checkText(gapText, limits.statement(), errors);
    List<QuestionAnswer.Gap> gaps = new ArrayList<>();
    root.path("gaps").forEach(gap -> gaps.add(readGap(gap, errors)));
    if (gaps.isEmpty() || gaps.size() > MAX_GAPS) {
      errors.add("gaps debe tener entre 1 y %d huecos".formatted(MAX_GAPS));
    }
    if (markerCount(gapText) != gaps.size()) {
      errors.add("text debe tener un " + GAP_MARKER + " por cada hueco de gaps");
    }
    return new QuestionAnswer.MissingWord(gapText, gaps);
  }

  private QuestionAnswer.Gap readGap(JsonNode gap, List<String> errors) {
    List<String> options = textList(gap.path("options"));
    if (options.size() < MIN_GAP_OPTIONS || options.size() > limits.choiceOptions()) {
      errors.add(
          "cada hueco debe tener entre %d y %d opciones".formatted(MIN_GAP_OPTIONS, limits.choiceOptions()));
    }
    options.forEach(option -> checkItem(option, "cada opción de un hueco", errors));
    if (hasRepeated(options)) {
      errors.add("las opciones de cada hueco deben ser distintas entre sí");
    }
    JsonNode index = gap.path("correctIndex");
    boolean validIndex =
        index.isIntegralNumber() && index.asInt() >= 0 && index.asInt() < options.size();
    if (!validIndex) {
      errors.add("correctIndex de cada hueco debe indicar una opción existente");
    }
    return new QuestionAnswer.Gap(options, validIndex ? index.asInt() : -1);
  }

  private void checkItem(String value, String field, List<String> errors) {
    if (value.isEmpty() || value.length() > limits.optionMaxChars()) {
      errors.add(field + " debe tener entre 1 y %d caracteres".formatted(limits.optionMaxChars()));
    }
  }

  private static String text(JsonNode node, String field) {
    JsonNode value = node.path(field);
    return value.isTextual() ? value.asText().trim() : "";
  }

  private static List<String> textList(JsonNode node) {
    List<String> values = new ArrayList<>();
    node.forEach(value -> values.add(value.isTextual() ? value.asText().trim() : ""));
    return values;
  }

  private static boolean hasRepeated(List<String> values) {
    Set<String> distinct = new HashSet<>();
    return values.stream().anyMatch(value -> !distinct.add(value.toLowerCase(Locale.ROOT)));
  }

  /** @param value texto con huecos, ya recortado
   * @param range largo admitido
   * @param errors errores acumulados */
  static void checkText(String value, GeneratorLimits.LengthRange range, List<String> errors) {
    int length = value.length();
    if (length < range.min() || length > range.max()) {
      errors.add("text debe tener entre %d y %d caracteres".formatted(range.min(), range.max()));
    }
  }

  /** @param value texto con huecos
   * @return cantidad de marcadores de hueco */
  static int markerCount(String value) {
    int count = 0;
    int from = value.indexOf(GAP_MARKER);
    while (from >= 0) {
      count++;
      from = value.indexOf(GAP_MARKER, from + GAP_MARKER.length());
    }
    return count;
  }
}
