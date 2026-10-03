package ar.edu.utn.frc.tup.piv.llm.application.service;

import java.math.BigDecimal;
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

  /** Constante cien. */
  public static final BigDecimal ONE_HUNDRED = BigDecimal.valueOf(100);
  /** Constante cero. */
  private static final BigDecimal ZERO = BigDecimal.ZERO;

  /** Valida las invariantes de la rúbrica efectiva. */
  public EffectiveRubric {
    Objects.requireNonNull(rubricVersionId, "rubricVersionId no puede ser nulo");
    Objects.requireNonNull(rubricKind, "rubricKind no puede ser nulo");
    if (dimensions == null || dimensions.isEmpty()) {
      throw new IllegalArgumentException("La rúbrica debe tener al menos una dimensión");
    }
    dimensions = List.copyOf(dimensions);

    Set<String> seenKeys = new HashSet<>();
    BigDecimal totalWeight = ZERO;
    for (var dim : dimensions) {
      if (dim.key() == null || dim.key().isBlank()) {
        throw new IllegalArgumentException("La clave de dimensión no puede ser vacía");
      }
      if (!seenKeys.add(dim.key())) {
        throw new IllegalArgumentException("Clave de dimensión repetida: " + dim.key());
      }
      if (dim.weight() == null || dim.weight().compareTo(ZERO) < 0 || dim.weight().compareTo(ONE_HUNDRED) > 0) {
        throw new IllegalArgumentException("Peso inválido para la dimensión: " + dim.key());
      }
      totalWeight = totalWeight.add(dim.weight());
    }
    if (totalWeight.compareTo(ONE_HUNDRED) != 0) {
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
