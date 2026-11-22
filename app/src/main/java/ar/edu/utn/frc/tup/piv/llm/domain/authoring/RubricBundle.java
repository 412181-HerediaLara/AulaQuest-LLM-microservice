package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

import java.util.List;

/** Rúbrica con niveles y casos de golden set, lista para revisar y confirmar.
 * @param dimensions dimensiones con sus tres niveles
 * @param goldenCases casos con nota y justificación por dimensión
 * @param provenance de dónde salió */
public record RubricBundle(List<RubricDimensionSpec> dimensions, List<ProposedGoldenCase> goldenCases,
    Provenance provenance) {
  /** Única versión del esquema que se acepta. */
  public static final int SCHEMA_VERSION = 1;
  /** Casos mínimos: los que pide un golden set para publicarse. */
  public static final int MIN_CASES = 3;
  /** Casos máximos: los que admite una versión de golden set. */
  public static final int MAX_CASES = 12;

  /** Copia las listas; la forma ya la validó quien lo armó. */
  public RubricBundle {
    dimensions = List.copyOf(dimensions);
    goldenCases = List.copyOf(goldenCases);
  }

  /** @return las claves de las dimensiones, en orden */
  public List<String> keys() {
    return dimensions.stream().map(RubricDimensionSpec::key).toList();
  }

  /** @param origin modo que lo armó
   * @param generatorVersion plantilla usada, o {@code null}
   * @param model modelo que lo generó, solo informativo, o {@code null} */
  public record Provenance(RubricAuthoringOrigin origin, String generatorVersion, String model) { }
}
