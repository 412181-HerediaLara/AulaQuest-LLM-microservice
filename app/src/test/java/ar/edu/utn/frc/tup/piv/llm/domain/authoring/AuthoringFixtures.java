package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

import java.math.BigDecimal;
import java.util.List;

/** Rúbricas y pedidos válidos para los tests del asistente del evaluador. */
public final class AuthoringFixtures {

  private AuthoringFixtures() {
  }

  /** @param key clave
   * @param weight peso
   * @return una dimensión válida */
  public static RubricDimensionSpec dimension(String key, int weight) {
    return new RubricDimensionSpec(key, "Nombre " + key, BigDecimal.valueOf(weight), "Qué evalúa " + key,
        new RubricAnchors(new RubricAnchor("No lo logra", 20, null), new RubricAnchor("A medias", 55, "ej"),
            new RubricAnchor("Lo logra", 90, null)));
  }

  /** @return pedido con dos dimensiones (60/40) */
  public static PromptDraftInput input() {
    return new PromptDraftInput("Evaluá si el alumno razona antes de pedir código.",
        List.of(dimension("autonomia", 60), dimension("claridad", 40)));
  }
}
