package ar.edu.utn.frc.tup.piv.llm.application.service;

import ar.edu.utn.frc.tup.piv.llm.application.service.EffectiveRubricResolver.EffectiveDimension;
import java.math.BigDecimal;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** La rúbrica efectiva que se aplica a un intento. Las claves quedan en
 * minúscula, que es como se le piden al modelo y como se validan.
 * @param rubricVersionId identificador de la versión de rúbrica
 * @param rubricKind clase de rúbrica aplicada
 * @param dimensions dimensiones que componen la rúbrica */
public record EffectiveRubric(
    UUID rubricVersionId,
    RubricKind rubricKind,
    List<EffectiveDimension> dimensions) {

  /** Constante cien. */
  public static final BigDecimal ONE_HUNDRED = BigDecimal.valueOf(100);
  /** Constante cero. */
  private static final BigDecimal ZERO = BigDecimal.ZERO;
  /** Decimales que admite la columna {@code weight NUMERIC(5,2)}. */
  private static final int MAX_WEIGHT_SCALE = 2;
  /** Clave válida: letras minúsculas, dígitos o guion bajo, sin espacios. */
  private static final Pattern VALID_KEY = Pattern.compile("[\\p{Ll}\\p{Nd}_]+");
  /** Campos propios del JSON del evaluador: una dimensión con esa clave se leería
   * a la vez como puntaje y como justificación o confianza. */
  private static final Set<String> RESERVED_KEYS =
      Set.of(ExplainedEvaluatorPrompt.JUSTIFICATION, ExplainedEvaluatorPrompt.CONFIDENCE);

  /** Normaliza las claves y valida las invariantes de la rúbrica efectiva. */
  public EffectiveRubric {
    Objects.requireNonNull(rubricVersionId, "rubricVersionId no puede ser nulo");
    Objects.requireNonNull(rubricKind, "rubricKind no puede ser nulo");
    if (dimensions == null || dimensions.isEmpty()) {
      throw new IllegalArgumentException("La rúbrica debe tener al menos una dimensión");
    }
    dimensions = dimensions.stream().map(EffectiveRubric::normalized).toList();

    Set<String> seenKeys = new HashSet<>();
    BigDecimal totalWeight = ZERO;
    for (var dim : dimensions) {
      if (!seenKeys.add(dim.key())) {
        throw new IllegalArgumentException("Clave de dimensión repetida: " + dim.key());
      }
      totalWeight = totalWeight.add(validWeight(dim));
    }
    if (totalWeight.compareTo(ONE_HUNDRED) != 0) {
      throw new IllegalArgumentException("Los pesos de la rúbrica deben sumar exactamente 100");
    }
  }

  /** @return el conjunto de claves de dimensión para validar la respuesta del modelo */
  public Set<String> keys() {
    return dimensions.stream()
        .map(EffectiveDimension::key)
        .collect(Collectors.collectingAndThen(Collectors.toSet(), Collections::unmodifiableSet));
  }

  private static EffectiveDimension normalized(EffectiveDimension dim) {
    if (dim.key() == null || dim.key().isBlank()) {
      throw new IllegalArgumentException("La clave de dimensión no puede ser vacía");
    }
    String key = dim.key().trim().toLowerCase(Locale.ROOT);
    if (!VALID_KEY.matcher(key).matches()) {
      throw new IllegalArgumentException(
          "Clave de dimensión inválida (solo minúsculas, dígitos o _): " + dim.key());
    }
    if (RESERVED_KEYS.contains(key)) {
      throw new IllegalArgumentException(
          "Clave de dimensión reservada para el formato del evaluador: " + dim.key());
    }
    return new EffectiveDimension(
        key, dim.label(), dim.criterion(), dim.anchors(), dim.weight(), dim.origin());
  }

  private static BigDecimal validWeight(EffectiveDimension dim) {
    BigDecimal weight = dim.weight();
    if (weight == null || weight.compareTo(ZERO) < 0 || weight.compareTo(ONE_HUNDRED) > 0) {
      throw new IllegalArgumentException("Peso inválido para la dimensión: " + dim.key());
    }
    if (weight.stripTrailingZeros().scale() > MAX_WEIGHT_SCALE) {
      throw new IllegalArgumentException(
          "El peso de " + dim.key() + " admite como máximo 2 decimales");
    }
    return weight;
  }
}
