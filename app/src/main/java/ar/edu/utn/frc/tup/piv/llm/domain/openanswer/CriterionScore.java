package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

import java.math.BigDecimal;
import java.util.Objects;

// Puntaje que el modelo le dio a un criterio (registro 2026-10-31). Es una
// sugerencia para el docente, nunca una nota.
/** @param key criterio evaluado
 * @param name nombre visible del criterio
 * @param weight peso del criterio
 * @param score puntaje del criterio, de 0 a 1
 * @param justification por qué, solo para el docente */
public record CriterionScore(String key, String name, BigDecimal weight, double score, String justification) {

  /** Largo máximo de la justificación de un criterio, en code points. */
  public static final int JUSTIFICATION_MAX_CHARS = 1000;

  /** Exige un puntaje de 0 a 1 y una justificación acotada. El peso queda
   * sin ceros de más ni notación científica: 100 se relee igual desde la
   * respuesta guardada, en vez de 1E+2.
   * @throws IllegalArgumentException si algún valor sale de rango */
  public CriterionScore {
    Objects.requireNonNull(key, "key");
    Objects.requireNonNull(name, "name");
    Objects.requireNonNull(weight, "weight");
    weight = weight.stripTrailingZeros();
    if (weight.scale() < 0) {
      weight = weight.setScale(0);
    }
    if (Double.isNaN(score) || score < 0 || score > 1) {
      throw new IllegalArgumentException("El puntaje de un criterio va de 0 a 1");
    }
    if (justification == null || justification.isBlank()
        || justification.codePointCount(0, justification.length()) > JUSTIFICATION_MAX_CHARS) {
      throw new IllegalArgumentException("La justificación de un criterio es obligatoria y tiene hasta "
          + JUSTIFICATION_MAX_CHARS + " caracteres");
    }
  }
}
