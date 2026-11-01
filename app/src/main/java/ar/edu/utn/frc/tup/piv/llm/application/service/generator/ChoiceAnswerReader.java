package ar.edu.utn.frc.tup.piv.llm.application.service.generator;

import ar.edu.utn.frc.tup.piv.llm.domain.generator.ChoiceConfig;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.GeneratorLimits;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.QuestionAnswer;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Lee y valida la respuesta de una pregunta de opción múltiple. */
final class ChoiceAnswerReader {

  /** Límites de cada pregunta. */
  private final GeneratorLimits.QuestionLimits limits;

  ChoiceAnswerReader(GeneratorLimits.QuestionLimits limitsParam) {
    this.limits = limitsParam;
  }

  // Con una forma pedida valida esa forma; sin ella, la configurada de siempre.
  QuestionAnswer read(JsonNode root, List<String> errors, ChoiceConfig choice) {
    if (choice == null) {
      return read(root, errors);
    }
    List<String> options = readOptions(root, choice.options(), errors);
    List<Integer> correct = readCorrectIndexes(root);
    boolean valid =
        correct.size() == choice.correct()
            && correct.stream().distinct().count() == correct.size()
            && correct.stream().allMatch(index -> index >= 0 && index < options.size());
    if (!valid) {
      errors.add(
          "correctOptionIndexes debe indicar "
              + choice.correct()
              + " opciones existentes y distintas");
    }
    return new QuestionAnswer.Choice(options, correct);
  }

  private List<String> readOptions(JsonNode root, int expected, List<String> errors) {
    JsonNode optionsNode = root.path("options");
    List<String> options = new ArrayList<>();
    if (optionsNode.isArray()) {
      optionsNode.forEach(option -> options.add(option.isTextual() ? option.asText().trim() : ""));
    }
    if (options.size() != expected) {
      errors.add("options debe tener exactamente " + expected + " opciones");
    }
    Set<String> distinct = new HashSet<>();
    boolean repeated = false;
    GeneratorLimits.LengthRange optionLength =
        new GeneratorLimits.LengthRange(1, limits.optionMaxChars());
    for (String option : options) {
      QuestionJsonReader.checkLength(option, "cada opción", optionLength, errors);
      repeated |= !distinct.add(option.toLowerCase(Locale.ROOT));
    }
    if (repeated) {
      errors.add("las opciones deben ser distintas entre sí");
    }
    return options;
  }

  private static List<Integer> readCorrectIndexes(JsonNode root) {
    List<Integer> correct = new ArrayList<>();
    JsonNode indexes = root.path("correctOptionIndexes");
    if (indexes.isArray()) {
      indexes.forEach(index -> correct.add(index.isIntegralNumber() ? index.asInt() : -1));
    } else if (root.path("correctOptionIndex").isIntegralNumber()) {
      correct.add(root.path("correctOptionIndex").asInt());
    }
    return correct;
  }

  QuestionAnswer read(JsonNode root, List<String> errors) {
    List<String> options = readOptions(root, limits.choiceOptions(), errors);
    if (root.path("correctOptionIndexes").isArray()) {
      errors.add("correctOptionIndexes solo se acepta si el pedido definió la forma de la pregunta");
    }
    JsonNode index = root.path("correctOptionIndex");
    if (!index.canConvertToInt() || !index.isIntegralNumber()
        || index.asInt() < 0 || index.asInt() >= options.size()) {
      errors.add("correctOptionIndex debe indicar una sola opción existente");
    }
    return new QuestionAnswer.Choice(options, index.canConvertToInt() ? index.asInt(-1) : -1);
  }
}
