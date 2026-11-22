package ar.edu.utn.frc.tup.piv.llm.domain.evaluationteam;

/** Cita del turno del alumno que justifica el nivel elegido en una dimensión.
 * @param turnIndex índice del turno en la transcripción, desde 0
 * @param text texto corto del turno que respalda el nivel */
public record TurnCitation(int turnIndex, String text) {
  /** Largo máximo de la cita, en caracteres: es un extracto, no el turno entero. */
  public static final int MAX_TEXT_LENGTH = 300;

  /** Exige un índice no negativo y un texto no vacío y corto. */
  public TurnCitation {
    if (turnIndex < 0) {
      throw new IllegalArgumentException("El índice de turno de la cita no puede ser negativo");
    }
    if (text == null || text.isBlank()) {
      throw new IllegalArgumentException("La cita necesita el texto del turno");
    }
    text = text.strip();
    if (text.length() > MAX_TEXT_LENGTH) {
      throw new IllegalArgumentException("La cita supera los " + MAX_TEXT_LENGTH + " caracteres");
    }
  }

  /** @param raw texto del turno tal como lo devolvió el modelo
   * @return el texto sin espacios sobrantes y cortado al máximo, para citar un
   *     extracto
   */
  public static String excerpt(String raw) {
    String stripped = raw == null ? "" : raw.strip();
    return stripped.length() <= MAX_TEXT_LENGTH ? stripped : stripped.substring(0, MAX_TEXT_LENGTH).strip();
  }
}
