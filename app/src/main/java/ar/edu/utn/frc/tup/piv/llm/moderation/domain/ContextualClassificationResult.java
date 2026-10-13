package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import java.util.Map;

/** Veredicto inmutable del clasificador contextual externo (OpenAI/Groq/etc).
 * @param flagged si el clasificador marcó el contenido como problemático
 * @param category categoría (o {@link ModerationReasonCode#CLEAN})
 * @param score score de confianza de la clasificación, acotado a [0.0, 1.0]
 * @param latencyMs latencia de la clasificación, en milisegundos
 * @param categoryScores scores por categoría devueltos por el clasificador */
public record ContextualClassificationResult(
    boolean flagged,
    String category,
    double score,
    long latencyMs,
    Map<String, Double> categoryScores) {
  /** Aplica defaults (categoría limpia, mapa inmutable vacío) y acota
   * score/latencia. */
  public ContextualClassificationResult {
    if (category == null) {
      category = ModerationReasonCode.CLEAN;
    }
    score = Math.max(0.0, Math.min(1.0, score));
    latencyMs = Math.max(0, latencyMs);
    categoryScores = immutableScores(categoryScores);
  }

  private static Map<String, Double> immutableScores(Map<String, Double> scores) {
    return scores == null ? Map.of() : Map.copyOf(scores);
  }

  /** @param latencyMs latencia de la clasificación, en milisegundos
   * @return un resultado de aprobación limpio */
  public static ContextualClassificationResult allow(long latencyMs) {
    return new ContextualClassificationResult(
        false, ModerationReasonCode.CLEAN, 0.0, latencyMs, Map.of());
  }

  /** @param category categoría de la clasificación que originó el rechazo
   * @param score score de confianza del rechazo
   * @param latencyMs latencia de la clasificación, en milisegundos
   * @return un resultado de rechazo sin scores por categoría */
  public static ContextualClassificationResult block(
      String category, double score, long latencyMs) {
    return new ContextualClassificationResult(true, category, score, latencyMs, Map.of());
  }

  /** @param category categoría de la clasificación que originó el rechazo
   * @param score score de confianza del rechazo
   * @param latencyMs latencia de la clasificación, en milisegundos
   * @param categoryScores scores por categoría devueltos por el clasificador
   * @return un resultado de rechazo con scores por categoría */
  public static ContextualClassificationResult block(
      String category, double score, long latencyMs, Map<String, Double> categoryScores) {
    return new ContextualClassificationResult(true, category, score, latencyMs, categoryScores);
  }
}
