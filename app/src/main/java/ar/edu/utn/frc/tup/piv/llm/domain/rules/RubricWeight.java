package ar.edu.utn.frc.tup.piv.llm.domain.rules;

import java.math.BigDecimal;
import java.util.Locale;

/**
 * Una dimensión de la rúbrica del curso con su peso.
 *
 * @param key clave de la dimensión, en minúsculas
 * @param weight peso de la dimensión; los pesos de la rúbrica suman 100
 */
public record RubricWeight(String key, BigDecimal weight) {

  /** Normaliza la clave. */
  public RubricWeight {
    key = normalize(key);
  }

  private static String normalize(String value) {
    return value == null ? "" : value.strip().toLowerCase(Locale.ROOT);
  }
}
