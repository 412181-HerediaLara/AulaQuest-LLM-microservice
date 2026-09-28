package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;

/** Validador de schema estricto de salida (H10·CA4). {@link
 * ModelFunction#TUTOR} espera texto libre (prosa socrática, dentro de un largo
 * razonable); {@link ModelFunction#EVALUATOR} espera un JSON con las cinco
 * dimensiones de la rúbrica (mismo shape que valida `valid_reference_scores`
 * en Postgres, para que `calibration_case_results.model_scores` nunca reciba
 * algo que la base rechazaría). Las demás funciones no tienen adaptador. */
public final class ModelResponseSchema {
  /** Dimensiones de score aplicadas por esta instancia. */
  private final List<String> scoreKeys;
  /** Largo máximo aceptado para una respuesta de prosa del tutor. */
  private static final int MAX_LENGTH = 4000;
  /** Score máximo válido para cada dimensión de la rúbrica. */
  private static final int MAX_SCORE = 100;
  /** Claves de las cinco dimensiones que debe traer el JSON de score del
   * evaluador. */
  private static final List<String> SCORE_KEYS =
      List.of("autonomy", "clarity", "compliance", "efficiency", "progression");
  /** Usado para parsear el JSON de score del evaluador. */
  private static final ObjectMapper MAPPER = new ObjectMapper();

  /** Crea el validador de respuestas del modelo. */
  public ModelResponseSchema() {
    this.scoreKeys = SCORE_KEYS;
  }

  /** Para EVALUATOR deja solo el objeto JSON (sin fences ni texto alrededor).
   * @param function función de IA que generó la respuesta
   * @param text respuesta cruda del modelo
   * @return el texto a validar y devolver */
  public String normalize(ModelFunction function, String text) {
    return function == ModelFunction.EVALUATOR ? JsonObjectExtractor.extract(text) : text;
  }

  /** @param function función de IA que generó la respuesta
   * @param text respuesta cruda del modelo a validar
   * @throws InvalidModelResponseException
   * @throws UnsupportedOperationException */
  public void validate(ModelFunction function, String text) {
    switch (function) {
      case TUTOR -> validateProse(text);
      case EVALUATOR -> validateScores(text);
      default ->
          throw new UnsupportedOperationException(
              "La función " + function + " todavía no tiene adaptador ni schema definido");
    }
  }

  private void validateProse(String text) {
    if (text == null || text.isBlank()) {
      throw new InvalidModelResponseException("La respuesta del modelo llegó vacía");
    }
    if (text.length() > MAX_LENGTH) {
      throw new InvalidModelResponseException(
          "La respuesta del modelo supera el límite de " + MAX_LENGTH + " caracteres");
    }
  }

  private void validateScores(String text) {
    JsonNode node = parse(text);
    if (!node.isObject() || node.size() != scoreKeys.size()) {
      throw new InvalidModelResponseException(
          "La respuesta del evaluador debe tener exactamente las cinco dimensiones");
    }
    for (String key : scoreKeys) {
      JsonNode value = node.get(key);
      if (value == null
          || !value.isIntegralNumber()
          || value.intValue() < 0
          || value.intValue() > MAX_SCORE) {
        throw new InvalidModelResponseException(
            "La dimensión '" + key + "' del evaluador debe ser un entero entre 0 y 100");
      }
    }
  }

  private JsonNode parse(String text) {
    if (text == null || text.isBlank()) {
      throw new InvalidModelResponseException("La respuesta del evaluador llegó vacía");
    }
    try {
      return MAPPER.readTree(text);
    } catch (Exception exception) {
      throw new InvalidModelResponseException(
          "La respuesta del evaluador no es JSON válido", exception);
    }
  }
}
