package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.function.Consumer;

/** Validador de schema estricto de salida (H10·CA4). {@link
 * ModelFunction#TUTOR} espera prosa socrática de largo razonable; {@link
 * ModelFunction#EVALUATOR}, un JSON con las dimensiones de la rúbrica (ver
 * {@link EvaluatorScoreSchema}); {@link ModelFunction#MODERATOR}, un texto
 * corto que interpreta quien lo invoca (clasificador de intención). Las demás
 * funciones no tienen adaptador. */
public final class ModelResponseSchema {
  /** Largo máximo aceptado para una respuesta de prosa del tutor. */
  private static final int MAX_LENGTH = 4000;
  /** Lector JSON del turno del copiloto de calibración. */
  private static final ObjectMapper JSON = new ObjectMapper();
  /** Claves de las cinco dimensiones institucionales, usadas por defecto. */
  private static final List<String> SCORE_KEYS =
      List.of("autonomy", "clarity", "compliance", "efficiency", "progression");

  /** Validación del JSON de puntajes del evaluador para esta instancia. */
  private final Consumer<String> evaluatorValidation;

  /** Validador con las cinco dimensiones por defecto y justificación y
   * confianza opcionales (calibración y shadow). */
  public ModelResponseSchema() {
    this.evaluatorValidation = new EvaluatorScoreSchema(SCORE_KEYS)::validate;
  }

  /** Validador de la nota explicada de producción: puntaje, justificación
   * por dimensión y confianza, para las claves de la rúbrica.
   * @param expectedScoreKeys claves de dimensión que define la rúbrica */
  public ModelResponseSchema(List<String> expectedScoreKeys) {
    this.evaluatorValidation = new ExplainedScoreSchema(expectedScoreKeys)::validate;
  }

  /** Creates a WP10-B structured score validator bound to its profile snapshot.
   * @param expectedScoreKeys active rubric dimensions
   * @param profileHash immutable profile hash
   * @param includeMetadata whether explanations are required
   * @return configured validator */
  public static ModelResponseSchema structuredScores(
      List<String> expectedScoreKeys, String profileHash, boolean includeMetadata) {
    if (profileHash == null) {
      // Sin perfil (evaluación de intentos) rige la nota explicada.
      return new ModelResponseSchema(expectedScoreKeys);
    }
    var validator = new StructuredEvaluatorScoreSchema(expectedScoreKeys, profileHash);
    Consumer<String> strict = includeMetadata
        ? validator::validate : validator::validateEnvelope;
    // El contrato se selecciona por el perfil de la corrida, nunca por el
    // contenido no confiable generado por el modelo.
    return new ModelResponseSchema(strict);
  }

  private ModelResponseSchema(Consumer<String> evaluatorValidationParam) {
    evaluatorValidation = evaluatorValidationParam;
  }

  /** Para EVALUATOR deja solo el objeto JSON (sin fences ni texto alrededor).
   * @param function función de IA que generó la respuesta
   * @param text respuesta cruda del modelo
   * @return el texto a validar y devolver */
  public String normalize(ModelFunction function, String text) {
    return function.jsonObjectResponse() ? JsonObjectExtractor.extract(text) : text;
  }

  /** @param function función de IA que generó la respuesta
   * @param text respuesta cruda del modelo a validar
   * @throws InvalidModelResponseException
   * @throws UnsupportedOperationException */
  public void validate(ModelFunction function, String text) {
    switch (function) {
      case TUTOR, MODERATOR, AGENT, CODE_AGENT -> validateProse(text);
      case EVALUATOR -> evaluatorValidation.accept(text);
      case AUTHORING -> validateAuthoring(text);
      case CALIBRATION_COPILOT -> validateCopilot(text);
      case EVALUATOR_B, EVALUATOR_ARBITER -> TeamEnvelopeValidator.validate(text);
      default ->
          throw new UnsupportedOperationException(
              "La función " + function + " todavía no tiene adaptador ni schema definido");
    }
  }

  // The ChangeSet is fully validated in ChangeSetJsonReader; here only an
  // empty response is discarded so the Gateway does not record it as valid.
  private static void validateAuthoring(String text) {
    if (text == null || text.isBlank()) {
      throw new InvalidModelResponseException("The model response was empty");
    }
  }

  // Turno del copiloto: objeto JSON con "message" (texto), "patch" y
  // "quick_options" (arreglos) y "stage_suggestion" (texto o null). El parche
  // completo se valida después, en su propio caso de uso; acá solo la forma.
  private static void validateCopilot(String text) {
    if (text == null || text.isBlank()) {
      throw new InvalidModelResponseException("La respuesta del modelo llegó vacía");
    }
    JsonNode root;
    try {
      root = JSON.readTree(text);
    } catch (JsonProcessingException malformed) {
      throw new InvalidModelResponseException("La respuesta del copiloto no es JSON válido", malformed);
    }
    if (root == null || !root.isObject()) {
      throw new InvalidModelResponseException("La respuesta del copiloto debe ser un objeto JSON");
    }
    if (!root.path("message").isTextual()) {
      throw new InvalidModelResponseException("La respuesta del copiloto no trae \"message\" de texto");
    }
    if (!root.path("patch").isArray() || !root.path("quick_options").isArray()) {
      throw new InvalidModelResponseException(
          "La respuesta del copiloto debe traer \"patch\" y \"quick_options\" como arreglos");
    }
    JsonNode stage = root.get("stage_suggestion");
    if (stage != null && !stage.isNull() && !stage.isTextual()) {
      throw new InvalidModelResponseException(
          "\"stage_suggestion\" debe ser texto o null");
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
}
