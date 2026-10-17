package ar.edu.utn.frc.tup.piv.llm.domain.rules;

import java.time.Instant;

/**
 * Un mensaje del alumno con la última respuesta previa del tutor.
 * @param learnerText texto del mensaje del alumno
 * @param tutorBefore respuesta previa del tutor; vacía si no hay
 * @param learnerAt hora del mensaje; null si no llegó
 * @param tutorAt hora de la respuesta previa; null si no hay o no llegó
 */
public record Exchange(
    String learnerText, String tutorBefore, Instant learnerAt, Instant tutorAt) {

  /**
   * Indica si hay respuesta previa del tutor.
   *
   * @return true si el tutor habló antes del mensaje
   */
  public boolean hasTutorBefore() {
    return !tutorBefore.isEmpty();
  }

  /**
   * Indica si se conocen las dos horas del intercambio.
   *
   * @return true si el mensaje y la respuesta previa traen hora
   */
  public boolean hasTimes() {
    return learnerAt != null && tutorAt != null && hasTutorBefore();
  }
}
