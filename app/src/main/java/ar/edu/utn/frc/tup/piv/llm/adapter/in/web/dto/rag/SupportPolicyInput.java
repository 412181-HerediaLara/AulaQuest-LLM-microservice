package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.rag;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Arma la política de respaldo desde HTTP: un valor fuera de rango responde
 * 422 con sus campos, sin dejar escapar la excepción de invariantes del dominio. */
final class SupportPolicyInput {
  /** Similitud coseno mínima aceptada. */
  private static final double MIN_SCORE = -1.0;

  /** Similitud coseno máxima aceptada. */
  private static final double MAX_SCORE = 1.0;

  /** Menor cantidad válida de fragmentos. */
  private static final int MIN_COUNT = 1;

  private SupportPolicyInput() { }

  /** @param minScore similitud mínima inclusiva
   * @param topK fragmentos considerados
   * @param minChunks fragmentos mínimos de respaldo
   * @return la política válida; con valores fuera de rango falla con
   *     {@code VALIDATION_ERROR} 422 */
  static SupportPolicy policy(double minScore, int topK, int minChunks) {
    List<Map<String, Object>> errors = new ArrayList<>();
    if (!Double.isFinite(minScore) || minScore < MIN_SCORE || minScore > MAX_SCORE) {
      errors.add(outOfRange("min_score", Map.of("min", MIN_SCORE, "max", MAX_SCORE)));
    }
    if (topK < MIN_COUNT) {
      errors.add(outOfRange("top_k", Map.of("min", MIN_COUNT)));
    }
    if (minChunks < MIN_COUNT || minChunks > topK) {
      errors.add(outOfRange("min_chunks", Map.of("min", MIN_COUNT, "max", Math.max(topK, MIN_COUNT))));
    }
    if (!errors.isEmpty()) {
      throw CatalogCodes.unprocessable("La política de respaldo está fuera de rango", errors);
    }
    return new SupportPolicy(minScore, topK, minChunks);
  }

  private static Map<String, Object> outOfRange(String field, Map<String, Object> params) {
    return CatalogCodes.fieldError(field, CatalogCodes.VALIDATION_OUT_OF_RANGE, params);
  }
}
