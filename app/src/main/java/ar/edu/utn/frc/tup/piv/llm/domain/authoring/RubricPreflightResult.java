package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

import java.util.List;
import java.util.Objects;

/** Respuesta de la validación previa: si alcanza para generar y qué falta.
 * @param sufficient si con el pedido alcanza para generar
 * @param missing qué falta, por dimensión
 * @param fingerprint huella del user prompt y las dimensiones validadas */
public record RubricPreflightResult(boolean sufficient, List<Missing> missing, String fingerprint) {

  /** Copia lo que falta. */
  public RubricPreflightResult {
    missing = List.copyOf(Objects.requireNonNullElse(missing, List.of()));
  }

  /** @param dimensionKey clave de la dimensión
   * @param reason por qué no alcanza */
  public record Missing(String dimensionKey, String reason) { }
}
