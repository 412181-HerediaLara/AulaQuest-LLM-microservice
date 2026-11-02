package ar.edu.utn.frc.tup.piv.llm.application.service.generator;

import ar.edu.utn.frc.tup.piv.llm.domain.generator.GeneratorLimits;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.QuestionAnswer;
import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiFunction;

/**
 * Lee las respuestas numéricas y Cloze. Las formas siguen las del banco de
 * Tema 04; cada error se suma a la lista para guiar la regeneración, igual
 * que en {@link QuestionJsonReader}.
 */
final class ClozeAnswerReader {

  /** Huecos mínimos de Cloze; con uno solo sería una pregunta común. */
  static final int MIN_BLANKS = 2;

  /** Huecos máximos de Cloze. */
  static final int MAX_BLANKS = 5;

  /** Clave del tipo de cada hueco. */
  private static final String TYPE = "type";

  /** Límites de cada pregunta. */
  private final GeneratorLimits.QuestionLimits limits;
  /** Lector de la opción múltiple de un hueco. */
  private final BiFunction<JsonNode, List<String>, QuestionAnswer> choice;
  /** Lector de la palabra de un hueco. */
  private final BiFunction<JsonNode, List<String>, QuestionAnswer> word;

  /**
   * Crea el lector; los huecos de opción múltiple y de palabra se validan con
   * las mismas reglas que la pregunta de ese tipo.
   *
   * @param limitsParam límites configurados de cada pregunta
   * @param choiceParam lector de opción múltiple
   * @param wordParam lector de una palabra
   */
  ClozeAnswerReader(
      GeneratorLimits.QuestionLimits limitsParam,
      BiFunction<JsonNode, List<String>, QuestionAnswer> choiceParam,
      BiFunction<JsonNode, List<String>, QuestionAnswer> wordParam) {
    this.limits = limitsParam;
    this.choice = choiceParam;
    this.word = wordParam;
  }

  /** @param root respuesta del modelo
   * @param errors errores acumulados
   * @return el valor y el margen leídos, válidos o no */
  static QuestionAnswer readNumeric(JsonNode root, List<String> errors) {
    JsonNode value = root.path("expectedValue");
    if (!value.isNumber()) {
      errors.add("expectedValue debe ser un número");
    }
    JsonNode tolerance = root.path("tolerance");
    boolean validTolerance = tolerance.isNumber() && tolerance.decimalValue().signum() >= 0;
    if (!validTolerance) {
      errors.add("tolerance debe ser un número mayor o igual a 0");
    }
    return new QuestionAnswer.Numeric(
        value.isNumber() ? value.decimalValue() : BigDecimal.ZERO,
        validTolerance ? tolerance.decimalValue() : BigDecimal.ZERO);
  }

  /** @param root respuesta del modelo
   * @param errors errores acumulados
   * @param teacherPoints si los puntos vienen del docente; si no, valen 1
   * @return el texto y los huecos leídos, válidos o no */
  QuestionAnswer readCloze(JsonNode root, List<String> errors, boolean teacherPoints) {
    JsonNode textNode = root.path("text");
    String text = textNode.isTextual() ? textNode.asText().trim() : "";
    // El texto de Cloze cumple el papel del enunciado: usa sus mismos límites.
    StructuredAnswerReader.checkText(text, limits.statement(), errors);
    List<QuestionAnswer.Blank> blanks = new ArrayList<>();
    root.path("blanks")
        .forEach(blank -> blanks.add(readBlank(blank, blanks.size() + 1, errors, teacherPoints)));
    if (blanks.size() < MIN_BLANKS || blanks.size() > MAX_BLANKS) {
      errors.add("blanks debe tener entre %d y %d huecos".formatted(MIN_BLANKS, MAX_BLANKS));
    }
    if (StructuredAnswerReader.markerCount(text) != blanks.size()) {
      errors.add("text debe tener un " + StructuredAnswerReader.GAP_MARKER + " por cada hueco de blanks");
    }
    return new QuestionAnswer.Cloze(text, blanks);
  }

  // Cada error lleva el número de hueco para que el modelo sepa cuál corregir.
  private QuestionAnswer.Blank readBlank(
      JsonNode blank, int number, List<String> errors, boolean teacherPoints) {
    List<String> blankErrors = new ArrayList<>();
    String type = blank.path(TYPE).isTextual() ? blank.path(TYPE).asText().trim() : "";
    QuestionAnswer answer =
        switch (type) {
          case "MULTIPLE_CHOICE" -> choice.apply(blank, blankErrors);
          case "SHORT_ANSWER" -> word.apply(blank, blankErrors);
          case "NUMERIC" -> readNumeric(blank, blankErrors);
          default -> {
            blankErrors.add("type debe ser MULTIPLE_CHOICE, SHORT_ANSWER o NUMERIC");
            yield new QuestionAnswer.SingleWord("");
          }
        };
    // El modelo no propone puntaje: si manda points se ignora y el hueco vale
    // 1.
    BigDecimal points =
        teacherPoints ? readPoints(blank.path("points"), blankErrors) : BigDecimal.ONE;
    blankErrors.forEach(error -> errors.add("hueco " + number + ": " + error));
    return new QuestionAnswer.Blank(points, answer);
  }

  // Los puntos que pone el docente al editar; 1 si no los manda.
  private static BigDecimal readPoints(JsonNode points, List<String> errors) {
    if (points.isMissingNode()) {
      return BigDecimal.ONE;
    }
    if (!points.isNumber() || points.decimalValue().signum() <= 0) {
      errors.add("points debe ser un número mayor que 0");
      return BigDecimal.ONE;
    }
    return points.decimalValue();
  }
}
