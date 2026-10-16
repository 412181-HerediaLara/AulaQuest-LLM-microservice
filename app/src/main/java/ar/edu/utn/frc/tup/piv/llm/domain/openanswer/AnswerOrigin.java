package ar.edu.utn.frc.tup.piv.llm.domain.openanswer;

import java.util.Objects;
import java.util.UUID;

// De qué pregunta generada salió el ítem que se corrige (HU84 de Tema 04).
// La posición identifica a la misma pregunta en todas las versiones.
/** @param generationRequestId pedido de generación
 * @param position posición de la pregunta en el borrador, desde 1 */
public record AnswerOrigin(UUID generationRequestId, int position) {

  /** Primera posición de un borrador. */
  public static final int FIRST_POSITION = 1;

  /** Exige el pedido y una posición válida.
   * @throws IllegalArgumentException si la posición es menor que 1 */
  public AnswerOrigin {
    Objects.requireNonNull(generationRequestId, "generationRequestId");
    if (position < FIRST_POSITION) {
      throw new IllegalArgumentException("La posición empieza en 1");
    }
  }
}
