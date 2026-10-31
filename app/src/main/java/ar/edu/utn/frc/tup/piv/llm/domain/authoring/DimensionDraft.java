package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

import ar.edu.utn.frc.tup.piv.llm.domain.RubricValidator;
import ar.edu.utn.frc.tup.piv.llm.domain.RubricValidator.DimensionCustomDefinition;
import java.math.BigDecimal;
import java.util.List;

/** Una dimensión que carga el docente antes de tener niveles.
 * @param key clave estable, en minúscula
 * @param name nombre visible
 * @param weight peso; las dimensiones suman 100
 * @param description qué evalúa la dimensión */
public record DimensionDraft(String key, String name, BigDecimal weight, String description) {

  /** Exige clave válida, nombre y descripción; el peso lo valida la rúbrica. */
  public DimensionDraft {
    if (key == null || !RubricDimensionSpec.KEY.matcher(key).matches()) {
      throw new IllegalArgumentException("key must be lowercase letters, digits or _ (max 40)");
    }
    AuthoringText.require(name, "name", RubricDimensionSpec.MAX_NAME);
    AuthoringText.require(description, "description", RubricDimensionSpec.MAX_DESCRIPTION);
  }

  /** @param anchors niveles bajo, medio y alto
   * @return la dimensión completa */
  public RubricDimensionSpec withAnchors(RubricAnchors anchors) {
    return new RubricDimensionSpec(key, name, weight, description, anchors);
  }

  /** @param dimensions dimensiones del docente
   * @return copia con 1 a 10 dimensiones, claves únicas y pesos que suman 100 */
  public static List<DimensionDraft> validated(List<DimensionDraft> dimensions) {
    if (dimensions == null || dimensions.isEmpty() || dimensions.size() > RubricSpecs.MAX_DIMENSIONS) {
      throw new IllegalArgumentException("dimensions must have between 1 and 10 items");
    }
    List<DimensionDraft> copy = List.copyOf(dimensions);
    RubricValidator.validateModularRubric(copy.stream()
        .map(d -> new DimensionCustomDefinition(d.key(), d.weight())).toList());
    return copy;
  }
}
