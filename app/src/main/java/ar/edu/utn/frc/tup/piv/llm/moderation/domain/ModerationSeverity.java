package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

/** Severidad de un veredicto. Se guarda como BAJA/MEDIA/ALTA (CHECK de V60) y
 * en el cable viaja como LOW/MEDIUM/HIGH (contrato de moderación 3.0.0).
 * {@code null} es PENDING o una decisión v1.1 anterior a la severidad. */
public enum ModerationSeverity {
  /** Se publica. */
  BAJA("LOW"),
  /** Se bloquea; el alumno puede apelar en el chat. */
  MEDIA("MEDIUM"),
  /** Se bloquea y chat avisa al docente. */
  ALTA("HIGH");

  /** Nombre que viaja en la API y en los eventos. */
  private final String wireName;

  ModerationSeverity(String wireParam) {
    this.wireName = wireParam;
  }

  /** @return el nombre de esta severidad en el cable */
  public String wire() {
    return wireName;
  }

  /** Traduce lo guardado al nombre del cable. No pensado para extensión.
   * @param stored BAJA, MEDIA, ALTA o {@code null} (PENDING)
   * @return LOW, MEDIUM, HIGH o {@code null}
   * @throws IllegalArgumentException si el valor guardado no existe */
  public static String toWire(String stored) {
    return stored == null ? null : valueOf(stored).wire();
  }
}
