package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ModelResponseSchemaTest {

  /** Respuesta explicada válida (US #4423): puntaje, justificación y confianza. */
  private static String explained(List<String> keys, String confidence) {
    String scores = keys.stream().map(k -> "\"" + k + "\":70").collect(Collectors.joining(","));
    String justifications =
        keys.stream().map(k -> "\"" + k + "\":\"Justificación de " + k + "\"").collect(Collectors.joining(","));
    return "{" + scores + ",\"justification\":{" + justifications + "},\"confidence\":" + confidence + "}";
  }

  @Test
  @DisplayName("rúbrica de 3 -> nota explicada de 3 -> pasa")
  void acceptsThreeDimensionsForThreeKeysRubric() {
    var keys = List.of("dim1", "dim2", "dim3");
    var schema = new ModelResponseSchema(keys);

    assertThatCode(() -> schema.validate(ModelFunction.EVALUATOR, explained(keys, "0.8")))
        .doesNotThrowAnyException();
  }

  @Test
  @DisplayName("rúbrica de 7 -> nota explicada de 7 -> pasa")
  void acceptsSevenDimensionsForSevenKeysRubric() {
    var keys = List.of("d1", "d2", "d3", "d4", "d5", "d6", "d7");
    var schema = new ModelResponseSchema(keys);

    assertThatCode(() -> schema.validate(ModelFunction.EVALUATOR, explained(keys, "0.55")))
        .doesNotThrowAnyException();
  }

  @Test
  @DisplayName("esquema por defecto (calibración) -> 5 enteros sin justificación -> pasa como antes")
  void acceptsFiveDimensionsForFiveKeysRubric() {
    var schema = new ModelResponseSchema();
    String json = "{\"autonomy\":70,\"clarity\":65,\"progression\":80,\"compliance\":90,\"efficiency\":60}";

    assertThatCode(() -> schema.validate(ModelFunction.EVALUATOR, json))
        .doesNotThrowAnyException();
  }

  @Test
  @DisplayName("esquema por defecto (calibración) conserva confianza entera opcional")
  void theDefaultSchemaKeepsTheCalibrationRulesUnchanged() {
    var schema = new ModelResponseSchema();
    String json = "{\"autonomy\":70,\"clarity\":65,\"progression\":80,\"compliance\":90,\"efficiency\":60,"
        + "\"justification\":{\"reason\":\"ok\"},\"confidence\":95}";

    assertThatCode(() -> schema.validate(ModelFunction.EVALUATOR, json))
        .doesNotThrowAnyException();
  }

  @Test
  @DisplayName("falta una clave de la rúbrica -> InvalidModelResponseException")
  void rejectsMissingRubricKey() {
    var schema = new ModelResponseSchema(List.of("clarity", "efficiency", "autonomy"));
    String json = explained(List.of("clarity", "efficiency"), "0.8");

    assertThatThrownBy(() -> schema.validate(ModelFunction.EVALUATOR, json))
        .isInstanceOf(InvalidModelResponseException.class)
        .hasMessageContaining("autonomy");
  }

  @Test
  @DisplayName("clave de más desconocida -> InvalidModelResponseException")
  void rejectsUnknownKey() {
    var keys = List.of("clarity", "efficiency");
    var schema = new ModelResponseSchema(keys);
    String json = explained(keys, "0.8").replaceFirst("\\{", "{\"unexpected\":50,");

    assertThatThrownBy(() -> schema.validate(ModelFunction.EVALUATOR, json))
        .isInstanceOf(InvalidModelResponseException.class)
        .hasMessageContaining("unexpected");
  }

  @Test
  @DisplayName("confianza en la escala vieja 0-100 -> InvalidModelResponseException")
  void rejectsConfidenceOnTheOldZeroToHundredScale() {
    var keys = List.of("clarity", "efficiency");
    var schema = new ModelResponseSchema(keys);

    assertThatThrownBy(() -> schema.validate(ModelFunction.EVALUATOR, explained(keys, "95")))
        .isInstanceOf(InvalidModelResponseException.class)
        .hasMessageContaining("confidence");
  }

  @Test
  @DisplayName("justificación o confianza nulas -> InvalidModelResponseException (CA2)")
  void rejectsNullJustificationOrConfidence() {
    var schema = new ModelResponseSchema(List.of("clarity", "efficiency"));
    String nullJustification = "{\"clarity\":80,\"efficiency\":90,\"justification\":null,\"confidence\":0.8}";
    String nullConfidence = "{\"clarity\":80,\"efficiency\":90,"
        + "\"justification\":{\"clarity\":\"a\",\"efficiency\":\"b\"},\"confidence\":null}";

    assertThatThrownBy(() -> schema.validate(ModelFunction.EVALUATOR, nullJustification))
        .isInstanceOf(InvalidModelResponseException.class)
        .hasMessageContaining("justification");
    assertThatThrownBy(() -> schema.validate(ModelFunction.EVALUATOR, nullConfidence))
        .isInstanceOf(InvalidModelResponseException.class)
        .hasMessageContaining("confidence");
  }

  @Test
  @DisplayName("justification no objeto -> InvalidModelResponseException")
  void rejectsNonObjectJustification() {
    var schema = new ModelResponseSchema(List.of("clarity", "efficiency"));
    String json = "{\"clarity\": 80, \"efficiency\": 90, \"justification\": \"string not allowed\", \"confidence\": 0.8}";

    assertThatThrownBy(() -> schema.validate(ModelFunction.EVALUATOR, json))
        .isInstanceOf(InvalidModelResponseException.class)
        .hasMessageContaining("justification");
  }

  @Test
  @DisplayName("falta la justificación de una dimensión -> InvalidModelResponseException (CA2)")
  void rejectsAMissingJustificationForOneDimension() {
    var schema = new ModelResponseSchema(List.of("clarity", "efficiency"));
    String json = "{\"clarity\":80,\"efficiency\":90,\"justification\":{\"clarity\":\"se entiende\"},\"confidence\":0.8}";

    assertThatThrownBy(() -> schema.validate(ModelFunction.EVALUATOR, json))
        .isInstanceOf(InvalidModelResponseException.class)
        .hasMessageContaining("efficiency");
  }

  @Test
  @DisplayName("justificación en blanco o de más de 280 caracteres -> InvalidModelResponseException")
  void rejectsBlankOrTooLongJustifications() {
    var schema = new ModelResponseSchema(List.of("clarity"));
    String blank = "{\"clarity\":80,\"justification\":{\"clarity\":\"   \"},\"confidence\":0.8}";
    String tooLong = "{\"clarity\":80,\"justification\":{\"clarity\":\"" + "x".repeat(281) + "\"},\"confidence\":0.8}";

    assertThatThrownBy(() -> schema.validate(ModelFunction.EVALUATOR, blank))
        .isInstanceOf(InvalidModelResponseException.class);
    assertThatThrownBy(() -> schema.validate(ModelFunction.EVALUATOR, tooLong))
        .isInstanceOf(InvalidModelResponseException.class)
        .hasMessageContaining("280");
  }

  @Test
  @DisplayName("justificación de una dimensión que no existe -> InvalidModelResponseException")
  void rejectsAJustificationForAnUnknownDimension() {
    var schema = new ModelResponseSchema(List.of("clarity"));
    String json = "{\"clarity\":80,\"justification\":{\"clarity\":\"a\",\"otra\":\"b\"},\"confidence\":0.8}";

    assertThatThrownBy(() -> schema.validate(ModelFunction.EVALUATOR, json))
        .isInstanceOf(InvalidModelResponseException.class);
  }

  @Test
  @DisplayName("confianza fuera de 0-1 -> InvalidModelResponseException; 0 y 1 pasan")
  void rejectsConfidenceOutOfRange() {
    var keys = List.of("clarity", "efficiency");
    var schema = new ModelResponseSchema(keys);

    assertThatThrownBy(() -> schema.validate(ModelFunction.EVALUATOR, explained(keys, "1.01")))
        .isInstanceOf(InvalidModelResponseException.class)
        .hasMessageContaining("confidence");
    assertThatThrownBy(() -> schema.validate(ModelFunction.EVALUATOR, explained(keys, "-0.1")))
        .isInstanceOf(InvalidModelResponseException.class)
        .hasMessageContaining("confidence");
    assertThatCode(() -> schema.validate(ModelFunction.EVALUATOR, explained(keys, "0")))
        .doesNotThrowAnyException();
    assertThatCode(() -> schema.validate(ModelFunction.EVALUATOR, explained(keys, "1")))
        .doesNotThrowAnyException();
  }

  @Test
  @DisplayName("ningún mensaje de error dice 'cinco dimensiones'")
  void errorMessagesDoNotMentionFiveDimensions() {
    var schema = new ModelResponseSchema(List.of("k1", "k2"));

    assertThatThrownBy(() -> schema.validate(ModelFunction.EVALUATOR, "{\"k1\": 50}"))
        .isInstanceOf(InvalidModelResponseException.class)
        .satisfies(e -> assertThat(e.getMessage()).doesNotContain("cinco"));

    assertThatThrownBy(() -> schema.validate(ModelFunction.EVALUATOR, "{\"k1\": 50, \"k2\": 50, \"k3\": 50}"))
        .isInstanceOf(InvalidModelResponseException.class)
        .satisfies(e -> assertThat(e.getMessage()).doesNotContain("cinco"));

    assertThatThrownBy(() -> schema.validate(ModelFunction.EVALUATOR, "[]"))
        .isInstanceOf(InvalidModelResponseException.class)
        .satisfies(e -> assertThat(e.getMessage()).doesNotContain("cinco"));
  }

  @Test
  @DisplayName("falla si la rúbrica no trae dimensiones")
  void rejectsEmptyScoreKeys() {
    var schema = new ModelResponseSchema(List.of());
    assertThatThrownBy(() -> schema.validate(ModelFunction.EVALUATOR, "{}"))
        .isInstanceOf(InvalidModelResponseException.class)
        .hasMessageContaining("dimensiones");
  }

  @Test
  @DisplayName("una corrida con perfil rechaza puntajes legacy aunque falte profileHash")
  void structuredProfileAlwaysRequiresItsEnvelope() {
    var schema = ModelResponseSchema.structuredScores(List.of("dim1", "dim2"), "profile-123", false);

    assertThatThrownBy(() -> schema.validate(ModelFunction.EVALUATOR, "{\"dim1\":90,\"dim2\":80}"))
        .isInstanceOf(InvalidModelResponseException.class);
  }

  /** Turno del copiloto de calibración: JSON con message, patch, quick_options y stage_suggestion. */
  @Test
  void acceptsACopilotTurnWithTheExpectedShape() {
    var schema = new ModelResponseSchema();

    assertThatCode(() -> schema.validate(ModelFunction.CALIBRATION_COPILOT,
        "{\"message\":\"Hola\",\"patch\":[],\"quick_options\":[\"Sí\"],\"stage_suggestion\":null}"))
        .doesNotThrowAnyException();
    assertThatCode(() -> schema.validate(ModelFunction.CALIBRATION_COPILOT,
        "{\"message\":\"Hola\",\"patch\":[{\"op\":\"x\"}],\"quick_options\":[],\"stage_suggestion\":\"temas\"}"))
        .doesNotThrowAnyException();
  }

  @Test
  void rejectsACopilotTurnThatIsNotJsonOrLacksTheRequiredFields() {
    var schema = new ModelResponseSchema();

    assertThatThrownBy(() -> schema.validate(ModelFunction.CALIBRATION_COPILOT, "texto libre"))
        .isInstanceOf(InvalidModelResponseException.class);
    assertThatThrownBy(() -> schema.validate(ModelFunction.CALIBRATION_COPILOT, "[]"))
        .isInstanceOf(InvalidModelResponseException.class);
    assertThatThrownBy(() -> schema.validate(ModelFunction.CALIBRATION_COPILOT,
        "{\"patch\":[],\"quick_options\":[],\"stage_suggestion\":null}"))
        .isInstanceOf(InvalidModelResponseException.class);
    assertThatThrownBy(() -> schema.validate(ModelFunction.CALIBRATION_COPILOT,
        "{\"message\":\"Hola\",\"patch\":{},\"quick_options\":[],\"stage_suggestion\":null}"))
        .isInstanceOf(InvalidModelResponseException.class);
    assertThatThrownBy(() -> schema.validate(ModelFunction.CALIBRATION_COPILOT,
        "{\"message\":\"Hola\",\"patch\":[],\"quick_options\":[],\"stage_suggestion\":3}"))
        .isInstanceOf(InvalidModelResponseException.class);
  }

  @Test
  void aCopilotTurnNeverFailsAsAFunctionWithoutSchema() {
    var schema = new ModelResponseSchema();

    assertThatThrownBy(() -> schema.validate(ModelFunction.CALIBRATION_COPILOT, ""))
        .isInstanceOf(InvalidModelResponseException.class)
        .isNotInstanceOf(UnsupportedOperationException.class);
  }
}
