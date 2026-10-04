package ar.edu.utn.frc.tup.piv.llm.domain.ai;

import java.util.List;

/** Validador de schema estricto de salida (H10·CA4). {@link
 * ModelFunction#TUTOR} espera texto libre (prosa socrática, dentro de un largo
 * razonable); {@link ModelFunction#EVALUATOR} espera un JSON con las dimensiones
 * de la rúbrica aplicable (ver {@link EvaluatorScoreSchema}). Las demás
 * funciones no tienen adaptador. */
public final class ModelResponseSchema {
  /** Largo máximo aceptado para una respuesta de prosa del tutor. */
  private static final int MAX_LENGTH = 4000;
  /** Claves de las cinco dimensiones institucionales, usadas por defecto. */
  private static final List<String> SCORE_KEYS =
      List.of("autonomy", "clarity", "compliance", "efficiency", "progression");

  /** Schema del JSON de puntajes del evaluador para esta instancia. */
  private final EvaluatorScoreSchema evaluatorSchema;

  /** Validador con las cinco dimensiones por defecto. */
  public ModelResponseSchema() {
    this(SCORE_KEYS);
  }

  /** Validador con claves parametrizadas por la rúbrica.
   * @param expectedScoreKeys claves de dimensión que define la rúbrica */
  public ModelResponseSchema(List<String> expectedScoreKeys) {
    this.evaluatorSchema = new EvaluatorScoreSchema(expectedScoreKeys);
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
      case EVALUATOR -> evaluatorSchema.validate(text);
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
}
