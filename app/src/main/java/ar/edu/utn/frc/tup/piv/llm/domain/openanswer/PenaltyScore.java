package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

import java.math.BigDecimal;
import java.util.Objects;

// Lo que descontó una penalización (registro 2026-11-12). Es una sugerencia
// para el docente, nunca una nota.
// `//` y no Javadoc: PMD CommentSize topa el Javadoc en 6 líneas.
// - key, name, weight: la penalización tal como vino en el pedido.
// - breach: cuánto no se cumplió la regla, de 0 (la cumple) a 1 (nada).
// - deduction: lo descontado, como fracción de la pregunta: weight/100 x breach.
// - justification: por qué, solo para el docente.
public record PenaltyScore(String key, String name, BigDecimal weight, double breach, double deduction,
    String justification) {

  /** Largo máximo de la justificación de una penalización, en code points. */
  public static final int JUSTIFICATION_MAX_CHARS = CriterionScore.JUSTIFICATION_MAX_CHARS;

  /** Exige los rangos y una justificación acotada; el peso queda sin ceros de
   * más, como en {@link CriterionScore}.
   * @throws IllegalArgumentException si algún valor sale de rango */
  public PenaltyScore {
    Objects.requireNonNull(key, "key");
    Objects.requireNonNull(name, "name");
    Objects.requireNonNull(weight, "weight");
    weight = weight.stripTrailingZeros();
    if (weight.scale() < 0) {
      weight = weight.setScale(0);
    }
    if (Double.isNaN(breach) || breach < 0 || breach > 1) {
      throw new IllegalArgumentException("El incumplimiento de una penalización va de 0 a 1");
    }
    if (Double.isNaN(deduction) || deduction < 0 || deduction > 1) {
      throw new IllegalArgumentException("El descuento de una penalización va de 0 a 1");
    }
    if (justification == null || justification.isBlank()
        || justification.codePointCount(0, justification.length()) > JUSTIFICATION_MAX_CHARS) {
      throw new IllegalArgumentException("La justificación de una penalización es obligatoria y tiene hasta "
          + JUSTIFICATION_MAX_CHARS + " caracteres");
    }
  }
}
