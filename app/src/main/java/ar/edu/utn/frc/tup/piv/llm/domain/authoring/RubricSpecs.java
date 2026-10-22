package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

import ar.edu.utn.frc.tup.piv.llm.domain.RubricValidator;
import ar.edu.utn.frc.tup.piv.llm.domain.RubricValidator.DimensionCustomDefinition;
import java.util.List;

/** Reglas de la rúbrica 1..N que comparten los pedidos del asistente. */
public final class RubricSpecs {
  /** Cantidad máxima de dimensiones. */
  public static final int MAX_DIMENSIONS = 10;

  private RubricSpecs() {
  }

  /** @param dimensions dimensiones del docente
   * @return copia inmutable, con 1 a 10 dimensiones y pesos que suman 100 */
  public static List<RubricDimensionSpec> validated(List<RubricDimensionSpec> dimensions) {
    if (dimensions == null || dimensions.isEmpty() || dimensions.size() > MAX_DIMENSIONS) {
      throw new IllegalArgumentException("dimensions must have between 1 and 10 items");
    }
    List<RubricDimensionSpec> copy = List.copyOf(dimensions);
    RubricValidator.validateModularRubric(copy.stream()
        .map(d -> new DimensionCustomDefinition(d.key(), d.weight())).toList());
    return copy;
  }
}
