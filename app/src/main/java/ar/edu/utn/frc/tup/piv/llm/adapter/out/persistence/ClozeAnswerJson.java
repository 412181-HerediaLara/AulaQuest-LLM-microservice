package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.domain.generator.QuestionAnswer;
import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * JSON de la columna {@code answer} para numérica y Cloze. No tienen formas
 * viejas: la lectura falla si falta un campo, igual que en
 * {@link DraftAnswerJson} para los tipos nuevos.
 */
final class ClozeAnswerJson {

  /** Valor esperado de la numérica. */
  private static final String EXPECTED_VALUE = "expected_value";
  /** Margen aceptado de la numérica. */
  private static final String TOLERANCE = "tolerance";
  /** Huecos de Cloze. */
  private static final String BLANKS = "blanks";
  /** Tipo de un hueco de Cloze. */
  private static final String TYPE = "type";
  /** Puntaje de un hueco de Cloze. */
  private static final String POINTS = "points";

  private ClozeAnswerJson() { }

  /** @param numeric respuesta numérica
   * @return el valor y el margen en snake_case */
  static Map<String, Object> numericModel(QuestionAnswer.Numeric numeric) {
    return Map.of(EXPECTED_VALUE, numeric.expectedValue(), TOLERANCE, numeric.tolerance());
  }

  /** @param cloze respuesta Cloze
   * @return el texto y los huecos en snake_case */
  static Map<String, Object> clozeModel(QuestionAnswer.Cloze cloze) {
    return Map.of(
        DraftAnswerJson.TEXT, cloze.text(),
        BLANKS, cloze.blanks().stream().map(ClozeAnswerJson::blankModel).toList());
  }

  /** @param node JSON guardado
   * @return la numérica; falla si falta un número */
  static QuestionAnswer.Numeric readNumeric(JsonNode node) {
    return new QuestionAnswer.Numeric(requiredNumber(node, EXPECTED_VALUE), requiredNumber(node, TOLERANCE));
  }

  /** @param node JSON guardado
   * @return la Cloze; falla si falta un campo o un hueco tiene tipo inválido */
  static QuestionAnswer.Cloze readCloze(JsonNode node) {
    List<QuestionAnswer.Blank> blanks = new ArrayList<>();
    DraftAnswerJson.requiredArray(node, BLANKS).forEach(blank -> blanks.add(readBlank(blank)));
    return new QuestionAnswer.Cloze(DraftAnswerJson.requiredText(node, DraftAnswerJson.TEXT), blanks);
  }

  // Cada hueco guarda su tipo, su puntaje y los campos de su tipo.
  private static Map<String, Object> blankModel(QuestionAnswer.Blank blank) {
    Map<String, Object> model = new LinkedHashMap<>();
    model.put(TYPE, blank.type().name());
    model.put(POINTS, blank.points());
    switch (blank.answer()) {
      case QuestionAnswer.Choice c -> {
        model.put(DraftAnswerJson.OPTIONS, c.options());
        model.put(DraftAnswerJson.CORRECT_OPTION_INDEX, c.correctIndex());
      }
      case QuestionAnswer.SingleWord sw -> model.put(DraftAnswerJson.CORRECT_ANSWER, sw.key());
      case QuestionAnswer.Numeric numeric -> model.putAll(numericModel(numeric));
      default -> throw new IllegalArgumentException("Hueco desconocido: " + blank.type());
    }
    return model;
  }

  private static QuestionAnswer.Blank readBlank(JsonNode blank) {
    QuestionAnswer answer =
        switch (DraftAnswerJson.requiredText(blank, TYPE)) {
          case "MULTIPLE_CHOICE" ->
              new QuestionAnswer.Choice(
                  DraftAnswerJson.requiredTexts(blank, DraftAnswerJson.OPTIONS),
                  DraftAnswerJson.requiredInt(blank, DraftAnswerJson.CORRECT_OPTION_INDEX));
          case "SHORT_ANSWER" ->
              new QuestionAnswer.SingleWord(DraftAnswerJson.requiredText(blank, DraftAnswerJson.CORRECT_ANSWER));
          case "NUMERIC" -> readNumeric(blank);
          default -> throw new IllegalStateException("La respuesta guardada tiene un hueco de tipo inválido");
        };
    return new QuestionAnswer.Blank(requiredNumber(blank, POINTS), answer);
  }

  private static BigDecimal requiredNumber(JsonNode node, String field) {
    JsonNode value = node.path(field);
    if (!value.isNumber()) {
      throw new IllegalStateException("La respuesta guardada no tiene el número " + field);
    }
    return value.decimalValue();
  }
}
