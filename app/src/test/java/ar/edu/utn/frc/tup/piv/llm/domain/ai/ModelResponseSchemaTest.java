package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ModelResponseSchemaTest {

  @Test
  @DisplayName("rúbrica de 3 -> respuesta de 3 -> pasa")
  void acceptsThreeDimensionsForThreeKeysRubric() {
    var schema = new ModelResponseSchema(List.of("dim1", "dim2", "dim3"));
    String json = "{\"dim1\": 80, \"dim2\": 90, \"dim3\": 70}";

    assertThatCode(() -> schema.validate(ModelFunction.EVALUATOR, json))
        .doesNotThrowAnyException();
  }

  @Test
  @DisplayName("rúbrica de 7 -> respuesta de 7 -> pasa")
  void acceptsSevenDimensionsForSevenKeysRubric() {
    var keys = List.of("d1", "d2", "d3", "d4", "d5", "d6", "d7");
    var schema = new ModelResponseSchema(keys);
    String json = "{\"d1\":10,\"d2\":20,\"d3\":30,\"d4\":40,\"d5\":50,\"d6\":60,\"d7\":70}";

    assertThatCode(() -> schema.validate(ModelFunction.EVALUATOR, json))
        .doesNotThrowAnyException();
  }

  @Test
  @DisplayName("rúbrica de 5 -> respuesta de 5 -> pasa y es byte-compatible con el esquema por defecto")
  void acceptsFiveDimensionsForFiveKeysRubric() {
    var schema = new ModelResponseSchema();
    String json = "{\"autonomy\":70,\"clarity\":65,\"progression\":80,\"compliance\":90,\"efficiency\":60}";

    assertThatCode(() -> schema.validate(ModelFunction.EVALUATOR, json))
        .doesNotThrowAnyException();
  }

  @Test
  @DisplayName("falta una clave de la rúbrica -> InvalidModelResponseException")
  void rejectsMissingRubricKey() {
    var schema = new ModelResponseSchema(List.of("clarity", "efficiency", "autonomy"));
    String json = "{\"clarity\": 80, \"efficiency\": 90}";

    assertThatThrownBy(() -> schema.validate(ModelFunction.EVALUATOR, json))
        .isInstanceOf(InvalidModelResponseException.class)
        .hasMessageContaining("autonomy");
  }

  @Test
  @DisplayName("clave de más desconocida -> InvalidModelResponseException")
  void rejectsUnknownKey() {
    var schema = new ModelResponseSchema(List.of("clarity", "efficiency"));
    String json = "{\"clarity\": 80, \"efficiency\": 90, \"unexpected\": 50}";

    assertThatThrownBy(() -> schema.validate(ModelFunction.EVALUATOR, json))
        .isInstanceOf(InvalidModelResponseException.class)
        .hasMessageContaining("unexpected");
  }

  @Test
  @DisplayName("justification como objeto y confidence como entero -> pasa")
  void acceptsJustificationObjectAndConfidenceInteger() {
    var schema = new ModelResponseSchema(List.of("clarity", "efficiency"));
    String json = "{\"clarity\": 80, \"efficiency\": 90, \"justification\": {\"reason\": \"good\"}, \"confidence\": 95}";

    assertThatCode(() -> schema.validate(ModelFunction.EVALUATOR, json))
        .doesNotThrowAnyException();
  }

  @Test
  @DisplayName("justification y confidence nulos -> pasa")
  void acceptsNullJustificationAndConfidence() {
    var schema = new ModelResponseSchema(List.of("clarity", "efficiency"));
    String json = "{\"clarity\": 80, \"efficiency\": 90, \"justification\": null, \"confidence\": null}";

    assertThatCode(() -> schema.validate(ModelFunction.EVALUATOR, json))
        .doesNotThrowAnyException();
  }

  @Test
  @DisplayName("justification no objeto -> InvalidModelResponseException")
  void rejectsNonObjectJustification() {
    var schema = new ModelResponseSchema(List.of("clarity", "efficiency"));
    String json = "{\"clarity\": 80, \"efficiency\": 90, \"justification\": \"string not allowed\"}";

    assertThatThrownBy(() -> schema.validate(ModelFunction.EVALUATOR, json))
        .isInstanceOf(InvalidModelResponseException.class)
        .hasMessageContaining("justification");
  }

  @Test
  @DisplayName("confidence fuera de 0-100 -> InvalidModelResponseException")
  void rejectsConfidenceOutOfRange() {
    var schema = new ModelResponseSchema(List.of("clarity", "efficiency"));
    String json = "{\"clarity\": 80, \"efficiency\": 90, \"confidence\": 101}";

    assertThatThrownBy(() -> schema.validate(ModelFunction.EVALUATOR, json))
        .isInstanceOf(InvalidModelResponseException.class)
        .hasMessageContaining("confidence");

    String jsonNegative = "{\"clarity\": 80, \"efficiency\": 90, \"confidence\": -1}";
    assertThatThrownBy(() -> schema.validate(ModelFunction.EVALUATOR, jsonNegative))
        .isInstanceOf(InvalidModelResponseException.class)
        .hasMessageContaining("confidence");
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
}
