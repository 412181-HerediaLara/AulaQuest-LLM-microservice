package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

import java.math.BigDecimal;
import java.util.regex.Pattern;

/** Una dimensión de la rúbrica 1..N tal como la escribe el docente.
 * @param key clave estable, en minúscula
 * @param name nombre visible
 * @param weight peso; las dimensiones suman 100
 * @param description qué evalúa la dimensión
 * @param anchors anclas bajo, medio y alto; {@code null} si la dimensión no tiene niveles (solo bundles v2) */
public record RubricDimensionSpec(
    String key, String name, BigDecimal weight, String description, RubricAnchors anchors) {
  /** Forma de la clave, igual que la de las rúbricas modulares. */
  static final Pattern KEY = Pattern.compile("[\\p{Ll}\\p{Nd}_]{1,40}");
  /** Largo máximo del nombre. */
  static final int MAX_NAME = 120;
  /** Largo máximo de la descripción. */
  static final int MAX_DESCRIPTION = 1000;

  /** Exige clave válida, nombre y descripción; las anclas son opcionales (dimensión sin niveles). El peso lo valida la rúbrica. */
  public RubricDimensionSpec {
    if (key == null || !KEY.matcher(key).matches()) {
      throw new IllegalArgumentException("key must be lowercase letters, digits or _ (max 40)");
    }
    AuthoringText.require(name, "name", MAX_NAME);
    AuthoringText.require(description, "description", MAX_DESCRIPTION);
  }
}
