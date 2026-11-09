package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.EvaluatorSchemaViolation.Violation;
import java.util.List;
import org.junit.jupiter.api.Test;

class ExplainedScoreSchemaTest {

  private static final String VALID =
      """
      {"claridad": 80, "rigor": 65,
       "justification": {"claridad": "Clara y ordenada", "rigor": "Falta una prueba"},
       "confidence": 0.8}
      """;

  private final ExplainedScoreSchema schema =
      new ExplainedScoreSchema(List.of("claridad", "rigor"));

  @Test
  void acceptsAResponseWithEveryDimensionJustificationAndConfidence() {
    assertThatCode(() -> schema.validate(VALID)).doesNotThrowAnyException();
  }

  @Test
  void rejectsAnEmptyOrBlankResponse() {
    assertThatThrownBy(() -> schema.validate(null))
        .isInstanceOf(InvalidModelResponseException.class)
        .hasMessageContaining("llegó vacía");
    assertThatThrownBy(() -> schema.validate("   "))
        .isInstanceOf(InvalidModelResponseException.class)
        .hasMessageContaining("llegó vacía");
  }

  @Test
  void rejectsTextThatIsNotJson() {
    assertThatThrownBy(() -> schema.validate("{no json"))
        .isInstanceOf(InvalidModelResponseException.class)
        .hasMessageContaining("no es JSON válido");
  }

  @Test
  void rejectsAJsonThatIsNotAnObject() {
    assertThatThrownBy(() -> schema.validate("[1, 2]"))
        .isInstanceOf(InvalidModelResponseException.class)
        .hasMessageContaining("debe ser un objeto JSON");
  }

  @Test
  void rejectsAScheduleWithoutDimensions() {
    ExplainedScoreSchema empty = new ExplainedScoreSchema(List.of());
    assertThatThrownBy(() -> empty.validate(VALID))
        .isInstanceOf(InvalidModelResponseException.class)
        .hasMessageContaining("no define dimensiones");
  }

  @Test
  void rejectsAScoreThatIsNotAnIntegerBetweenZeroAndOneHundred() {
    String negative = VALID.replace("\"rigor\": 65", "\"rigor\": -1");
    String tooHigh = VALID.replace("\"rigor\": 65", "\"rigor\": 101");
    String decimal = VALID.replace("\"rigor\": 65", "\"rigor\": 6.5");
    String missing = VALID.replace("\"rigor\": 65,", "");

    for (String text : List.of(negative, tooHigh, decimal, missing)) {
      assertThatThrownBy(() -> schema.validate(text))
          .isInstanceOf(InvalidModelResponseException.class)
          .hasMessageContaining("'rigor' del evaluador debe ser un entero entre 0 y 100");
    }
  }

  @Test
  void rejectsAMissingOrNonObjectJustificationBlock() {
    String missing = VALID.replace("\"justification\": {\"claridad\": \"Clara y ordenada\", \"rigor\": \"Falta una prueba\"},", "");
    String asArray = VALID.replace(
        "{\"claridad\": \"Clara y ordenada\", \"rigor\": \"Falta una prueba\"}", "[]");

    for (String text : List.of(missing, asArray)) {
      assertThatThrownBy(() -> schema.validate(text))
          .isInstanceOf(InvalidModelResponseException.class)
          .hasMessageContaining("Falta el objeto 'justification'");
    }
  }

  @Test
  void rejectsADimensionWithoutAJustificationOrWithABlankOne() {
    String withoutRigor = VALID.replace(", \"rigor\": \"Falta una prueba\"", "");
    String blankRigor = VALID.replace("\"Falta una prueba\"", "\"   \"");

    assertThatThrownBy(() -> schema.validate(withoutRigor))
        .isInstanceOf(InvalidModelResponseException.class)
        .hasMessageContaining("Falta la justificación de 'rigor'");
    assertThatThrownBy(() -> schema.validate(blankRigor))
        .isInstanceOf(InvalidModelResponseException.class)
        .hasMessageContaining("Falta la justificación de 'rigor'");
  }

  @Test
  void rejectsAJustificationOfMoreThan280Characters() {
    String longText = "x".repeat(ExplainedScoreSchema.MAX_JUSTIFICATION_LENGTH + 1);
    String text = VALID.replace("\"Falta una prueba\"", "\"" + longText + "\"");

    assertThatThrownBy(() -> schema.validate(text))
        .isInstanceOf(InvalidModelResponseException.class)
        .hasMessageContaining("supera los 280 caracteres");
  }

  @Test
  void rejectsJustificationsForDimensionsThatDoNotExist() {
    String extra = VALID.replace(
        "\"Falta una prueba\"}",
        "\"Falta una prueba\", \"extra\": \"Sobra\"}");

    assertThatThrownBy(() -> schema.validate(extra))
        .isInstanceOf(InvalidModelResponseException.class)
        .hasMessageContaining("justificaciones de dimensiones que no existen");
  }

  @Test
  void rejectsAMissingOrNonNumericConfidence() {
    String missing =
        "{\"claridad\": 80, \"rigor\": 65, \"justification\": "
            + "{\"claridad\": \"Clara\", \"rigor\": \"Falta\"}}";
    String asText = VALID.replace("0.8", "\"alta\"");

    assertThatThrownBy(() -> schema.validate(missing))
        .isInstanceOf(InvalidModelResponseException.class)
        .hasMessageContaining("Falta 'confidence'");
    assertThatThrownBy(() -> schema.validate(asText))
        .isInstanceOf(InvalidModelResponseException.class)
        .hasMessageContaining("Falta 'confidence'");
  }

  @Test
  void rejectsConfidenceOutsideZeroAndOne() {
    String above = VALID.replace("0.8", "1.5");
    String below = VALID.replace("0.8", "-0.1");

    for (String text : List.of(above, below)) {
      assertThatThrownBy(() -> schema.validate(text))
          .isInstanceOf(InvalidModelResponseException.class)
          .hasMessageContaining("'confidence' debe estar entre 0 y 1");
    }
  }

  @Test
  void rejectsAnUnknownTopLevelField() {
    String text = VALID.replace("\"confidence\": 0.8", "\"confidence\": 0.8, \"extra\": 1");

    assertThatThrownBy(() -> schema.validate(text))
        .isInstanceOf(InvalidModelResponseException.class)
        .hasMessageContaining("Campo desconocido 'extra'");
  }

  @Test
  void everyRejectionCarriesTheBrokenRuleAndTheDimensionToLog() {
    String longText = "x".repeat(281);
    String tooLong = VALID.replace("Falta una prueba", longText);
    String extraField = VALID.replace("\"confidence\"", "\"extra\": 1, \"confidence\"");
    String badScore = VALID.replace("\"rigor\": 65", "\"rigor\": 6.5");

    assertThat(violationOf(tooLong).violation()).isEqualTo(Violation.JUSTIFICATION_TOO_LONG);
    assertThat(violationOf(tooLong).dimension()).isEqualTo("rigor");
    assertThat(violationOf(extraField).violation()).isEqualTo(Violation.UNKNOWN_FIELD);
    assertThat(violationOf(badScore).violation()).isEqualTo(Violation.SCORE_INVALID);
    assertThat(violationOf(badScore).dimension()).isEqualTo("rigor");
    assertThat(violationOf("{no json").violation()).isEqualTo(Violation.NOT_JSON);
    assertThat(violationOf(null).violation()).isEqualTo(Violation.EMPTY);
  }

  private EvaluatorSchemaViolation violationOf(String text) {
    return catchThrowableOfType(EvaluatorSchemaViolation.class, () -> schema.validate(text));
  }
}
