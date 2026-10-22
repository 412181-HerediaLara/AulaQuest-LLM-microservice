package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

import java.util.List;

/** Prompt detallado propuesto. Es solo una propuesta: no activa nada hasta
 * que el docente lo apruebe o lo edite.
 * @param detailedPrompt prompt detallado para el evaluador del tutor
 * @param warnings ambigüedades, supuestos o pesos inconsistentes
 * @param generatorVersion versión de la plantilla con que se generó
 * @param modelId modelo que lo generó */
public record PromptDraftResult(
    String detailedPrompt, List<DraftWarning> warnings, String generatorVersion, String modelId) {
  /** Largo máximo del prompt detallado. */
  public static final int MAX_DETAILED_PROMPT = 12_000;
  /** Cantidad máxima de advertencias. */
  public static final int MAX_WARNINGS = 20;

  /** Exige un prompt no vacío y acotado, y pocas advertencias. */
  public PromptDraftResult {
    if (detailedPrompt == null || detailedPrompt.isBlank() || detailedPrompt.length() > MAX_DETAILED_PROMPT) {
      throw new InvalidAuthoringOutputException("detailed_prompt must have 1 to 12000 characters");
    }
    warnings = warnings == null ? List.of() : List.copyOf(warnings);
    if (warnings.size() > MAX_WARNINGS) {
      throw new InvalidAuthoringOutputException("too many warnings");
    }
  }
}
