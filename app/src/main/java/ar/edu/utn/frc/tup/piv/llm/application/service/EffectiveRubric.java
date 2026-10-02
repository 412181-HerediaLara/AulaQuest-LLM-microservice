package ar.edu.utn.frc.tup.piv.llm.application.service;

import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/** La rúbrica efectiva que se aplica a un intento.
 * @param rubricVersionId identificador de la versión de rúbrica
 * @param rubricKind clase de rúbrica aplicada
 * @param dimensions dimensiones que componen la rúbrica */
public record EffectiveRubric(
    UUID rubricVersionId,
    RubricKind rubricKind,
    List<EffectiveRubricResolver.EffectiveDimension> dimensions) {

  /** Peso total requerido y valor máximo de una dimensión. */
  private static final int ONE_HUNDRED = 100;

  /** Valida las invariantes de la rúbrica efectiva. */
  public EffectiveRubric {
    Objects.requireNonNull(rubricVersionId, "rubricVersionId no puede ser nulo");
    Objects.requireNonNull(rubricKind, "rubricKind no puede ser nulo");
    if (dimensions == null || dimensions.isEmpty()) {
      throw new IllegalArgumentException("La rúbrica debe tener al menos una dimensión");
    }
    dimensions = List.copyOf(dimensions);

    Set<String> seenKeys = new HashSet<>();
    int totalWeight = 0;
    for (var dim : dimensions) {
      if (dim.key() == null || dim.key().isBlank()) {
        throw new IllegalArgumentException("La clave de dimensión no puede ser vacía");
      }
      if (!seenKeys.add(dim.key())) {
        throw new IllegalArgumentException("Clave de dimensión repetida: " + dim.key());
      }
      if (dim.weight() == null || dim.weight().intValue() < 0 || dim.weight().intValue() > ONE_HUNDRED) {
        throw new IllegalArgumentException("Peso inválido para la dimensión: " + dim.key());
      }
      totalWeight += dim.weight().intValue();
    }
    if (totalWeight != ONE_HUNDRED) {
      throw new IllegalArgumentException("Los pesos de la rúbrica deben sumar exactamente 100");
    }
  }

  /** @return el conjunto de claves de dimensión para validar la respuesta del modelo */
  public Set<String> keys() {
    return dimensions.stream()
        .map(EffectiveRubricResolver.EffectiveDimension::key)
        .collect(Collectors.collectingAndThen(Collectors.toSet(), Collections::unmodifiableSet));
  }
}
