package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

/** Un ancla de una dimensión: qué se ve en ese nivel y qué nota le toca.
 * @param behavior conducta observable en ese nivel
 * @param referenceScore nota de referencia, entera de 0 a 100
 * @param example ejemplo opcional, o {@code null} */
public record RubricAnchor(String behavior, int referenceScore, String example) {
  /** Largo máximo de la conducta y del ejemplo. */
  static final int MAX_TEXT = 1000;
  /** Nota máxima de una referencia. */
  static final int MAX_SCORE = 100;

  /** Exige conducta, nota entre 0 y 100 y textos acotados. */
  public RubricAnchor {
    AuthoringText.require(behavior, "behavior", MAX_TEXT);
    AuthoringText.optional(example, "example", MAX_TEXT);
    if (referenceScore < 0 || referenceScore > MAX_SCORE) {
      throw new IllegalArgumentException("reference_score must be between 0 and 100");
    }
  }
}
