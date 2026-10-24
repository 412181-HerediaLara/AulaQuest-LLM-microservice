package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

import java.util.Objects;

// Rúbrica que el asistente sugiere para una pregunta abierta (L5). Es solo
// una propuesta para el docente: no se guarda ni se aplica sola.
/** @param gradingInstructions rúbrica sugerida, para copiar a la pregunta
 * @param rationale qué propone y por qué, solo para el docente
 * @param model modelo que la produjo
 * @param promptVersion versión del prompt del asistente */
public record RubricSuggestion(
    String gradingInstructions,
    String rationale,
    String model,
    String promptVersion) {

  /** Largo máximo de la explicación. */
  public static final int RATIONALE_MAX_CHARS = 1000;

  /** Exige una rúbrica que entre en grading_instructions y una explicación acotada.
   * @throws IllegalArgumentException si algún texto no es válido */
  public RubricSuggestion {
    if (gradingInstructions == null || gradingInstructions.isBlank()
        || gradingInstructions.length() > PredefinedRubric.INSTRUCTIONS_MAX_CHARS) {
      throw new IllegalArgumentException("La rúbrica sugerida es obligatoria y tiene hasta "
          + PredefinedRubric.INSTRUCTIONS_MAX_CHARS + " caracteres");
    }
    if (rationale == null || rationale.isBlank() || rationale.length() > RATIONALE_MAX_CHARS) {
      throw new IllegalArgumentException(
          "La explicación es obligatoria y tiene hasta " + RATIONALE_MAX_CHARS + " caracteres");
    }
    Objects.requireNonNull(model, "model");
    Objects.requireNonNull(promptVersion, "promptVersion");
  }
}
