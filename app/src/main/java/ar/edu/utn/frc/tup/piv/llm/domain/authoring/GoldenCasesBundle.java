package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

import java.util.List;

/** Casos de prueba para una rúbrica ya publicada, sin la rúbrica.
 * @param goldenCases casos con nota y justificación por dimensión
 * @param provenance de dónde salieron, o {@code null} */
public record GoldenCasesBundle(List<ProposedGoldenCase> goldenCases, RubricBundle.Provenance provenance) {

  /** Copia inmutable de los casos; la forma ya la validó quien lo armó. */
  public GoldenCasesBundle {
    goldenCases = List.copyOf(goldenCases);
  }
}
