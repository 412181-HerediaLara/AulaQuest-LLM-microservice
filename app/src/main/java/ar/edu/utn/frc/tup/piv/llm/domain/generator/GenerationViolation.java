package ar.edu.utn.frc.tup.piv.llm.domain.generator;

import java.util.Map;

/**
 * Violación estructurada de un pedido de generación (errors[]).
 *
 * @param field campo del formulario que incumple la regla
 * @param code código de validación en SCREAMING_SNAKE_CASE
 * @param params datos variables de la regla (min, max, sum, allowed)
 */
public record GenerationViolation(String field, String code, Map<String, Object> params) {

  /** Crea una violación sin parámetros.
   *
   * @param field campo que incumple la regla
   * @param code código de validación
   * @return la violación construida
   */
  public static GenerationViolation of(String field, String code) {
    return new GenerationViolation(field, code, Map.of());
  }
}
