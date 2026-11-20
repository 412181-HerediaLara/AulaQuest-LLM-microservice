package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

import java.util.List;

/** Las tres anclas de una dimensión.
 * @param low nivel bajo
 * @param medium nivel medio
 * @param high nivel alto */
public record RubricAnchors(RubricAnchor low, RubricAnchor medium, RubricAnchor high) {

  /** Exige los tres niveles. */
  public RubricAnchors {
    if (low == null || medium == null || high == null) {
      throw new IllegalArgumentException("anchors need low, medium and high");
    }
  }

  /** @return las notas de referencia de las tres anclas: bajo, medio y alto */
  public List<Integer> scores() {
    return List.of(low.referenceScore(), medium.referenceScore(), high.referenceScore());
  }
}
