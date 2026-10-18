package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;

/** Metadata explicada del evaluador: solo justificación por criterio y confianza en [0, 1]. */
class EvaluatorMetadataValidatorTest {

  private static final ObjectMapper JSON = new ObjectMapper();
  private final EvaluatorMetadataValidator validator =
      new EvaluatorMetadataValidator(List.of("c1", "c2"));

  @Test
  void acceptsOneBoundedJustificationPerCriterionAndAValidConfidence() {
    assertThatCode(() -> validator.validate(json(
        "{\"justification\":{\"c1\":\"Cumple\",\"c2\":\"" + "x".repeat(280) + "\"},"
            + "\"confidence\":1}")))
        .doesNotThrowAnyException();
    assertThatCode(() -> validator.validate(json(
        "{\"justification\":{\"c1\":\"a\",\"c2\":\"b\"},\"confidence\":0}")))
        .doesNotThrowAnyException();
  }

  @ParameterizedTest
  @ValueSource(strings = {
      "[]",
      "{\"justification\":{\"c1\":\"a\",\"c2\":\"b\"},\"confidence\":0.5,\"extra\":1}"})
  void rejectsNonObjectsAndUnknownProperties(String metadata) {
    assertThatThrownBy(() -> validator.validate(json(metadata)))
        .isInstanceOf(InvalidModelResponseException.class)
        .hasMessageContaining("Metadata explicada del evaluador");
  }

  @ParameterizedTest
  @ValueSource(strings = {
      "{\"confidence\":0.5}",
      "{\"justification\":\"texto\",\"confidence\":0.5}",
      "{\"justification\":{\"c1\":\"a\"},\"confidence\":0.5}"})
  void rejectsMissingOrMisshapedJustifications(String metadata) {
    assertThatThrownBy(() -> validator.validate(json(metadata)))
        .isInstanceOf(InvalidModelResponseException.class)
        .hasMessageContaining("justification");
  }

  @ParameterizedTest
  @ValueSource(strings = {
      "{\"justification\":{\"c1\":\"a\",\"c2\":\"b\"}}",
      "{\"justification\":{\"c1\":\"a\",\"c2\":\"b\"},\"confidence\":\"alta\"}",
      "{\"justification\":{\"c1\":\"a\",\"c2\":\"b\"},\"confidence\":-0.1}",
      "{\"justification\":{\"c1\":\"a\",\"c2\":\"b\"},\"confidence\":1.01}"})
  void rejectsConfidenceOutsideTheUnitInterval(String metadata) {
    assertThatThrownBy(() -> validator.validate(json(metadata)))
        .isInstanceOf(InvalidModelResponseException.class)
        .hasMessageContaining("confidence");
  }

  @ParameterizedTest
  @ValueSource(strings = {
      "{\"justification\":{\"c1\":\"a\",\"otro\":\"b\"},\"confidence\":0.5}",
      "{\"justification\":{\"c1\":\"a\",\"c2\":3},\"confidence\":0.5}",
      "{\"justification\":{\"c1\":\"a\",\"c2\":\"  \"},\"confidence\":0.5}"})
  void rejectsMissingBlankOrNonTextualJustifications(String metadata) {
    assertThatThrownBy(() -> validator.validate(json(metadata)))
        .isInstanceOf(InvalidModelResponseException.class)
        .hasMessageContaining("Justificación inválida para c2");
  }

  @Test
  void rejectsJustificationsLongerThanTheLimit() {
    assertThatThrownBy(() -> validator.validate(json(
        "{\"justification\":{\"c1\":\"" + "x".repeat(281) + "\",\"c2\":\"b\"},"
            + "\"confidence\":0.5}")))
        .isInstanceOf(InvalidModelResponseException.class)
        .hasMessageContaining("máximo 280");
  }

  private static JsonNode json(String raw) throws Exception {
    return JSON.readTree(raw);
  }
}
