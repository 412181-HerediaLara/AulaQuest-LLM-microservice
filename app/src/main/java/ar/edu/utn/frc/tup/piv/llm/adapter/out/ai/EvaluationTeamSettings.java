package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import java.util.Locale;
import java.util.Set;

// Ajustes del evaluador B y del árbitro (llm.evaluation-team.*).
// `//` y no Javadoc: Checkstyle pide un @param por componente.
// El modelo por defecto es el del stack; rige la asignación de la función.
public record EvaluationTeamSettings(
    String evaluatorBModelId, String evaluatorBReasoningEffort, int evaluatorBMaxOutputTokens,
    String arbiterModelId, String arbiterReasoningEffort, int arbiterMaxOutputTokens) {

  /** Valores admitidos para el esfuerzo de razonamiento. */
  private static final Set<String> EFFORTS = Set.of("none", "low", "medium", "high");

  /** Tope mínimo admitido. */
  private static final int MIN_TOKENS = 1;

  /** Tope por defecto de B, que razona: el del evaluador. */
  private static final int DEFAULT_B_MAX_OUTPUT_TOKENS = 8192;

  /** Tope por defecto del árbitro: una decisión corta por dimensión. */
  private static final int DEFAULT_ARBITER_MAX_OUTPUT_TOKENS = 2048;

  /** Normaliza los esfuerzos y exige topes positivos. */
  public EvaluationTeamSettings {
    evaluatorBReasoningEffort = effort(evaluatorBReasoningEffort, "evaluator-b");
    arbiterReasoningEffort = effort(arbiterReasoningEffort, "arbiter");
    if (evaluatorBMaxOutputTokens < MIN_TOKENS) {
      throw new IllegalArgumentException("llm.evaluation-team.evaluator-b.max-output-tokens debe ser positivo");
    }
    if (arbiterMaxOutputTokens < MIN_TOKENS) {
      throw new IllegalArgumentException("llm.evaluation-team.arbiter.max-output-tokens debe ser positivo");
    }
  }

  private static String effort(String raw, String member) {
    String value = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
    if (value.isEmpty()) {
      return null;
    }
    if (!EFFORTS.contains(value)) {
      throw new IllegalArgumentException(
          "llm.evaluation-team." + member + ".reasoning-effort debe ser none, low, medium, high o vacío");
    }
    return value;
  }

  /** @return valores por defecto, para tests */
  public static EvaluationTeamSettings unset() {
    return new EvaluationTeamSettings(null, null, DEFAULT_B_MAX_OUTPUT_TOKENS, null, null,
        DEFAULT_ARBITER_MAX_OUTPUT_TOKENS);
  }
}
