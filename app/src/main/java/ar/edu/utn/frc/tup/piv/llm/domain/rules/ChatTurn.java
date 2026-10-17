package ar.edu.utn.frc.tup.piv.llm.domain.rules;

import java.time.Instant;
import java.util.Locale;

/**
 * Un turno del chat del alumno con el tutor.
 *
 * @param role rol del turno: student o tutor
 * @param content texto del turno; nunca es null
 * @param at hora UTC del turno; null si no llegó
 * @param outcome completed, blocked o unavailable; null si no llegó
 */
public record ChatTurn(String role, String content, Instant at, String outcome) {

  /** Rol con que se marcan los turnos del alumno. */
  private static final String STUDENT = "student";

  /** Rol con que se marcan los turnos del tutor. */
  private static final String TUTOR = "tutor";

  /** Resultado de un turno que el tutor bloqueó. */
  private static final String BLOCKED = "blocked";

  /** Resultado de un turno sin respuesta del tutor. */
  private static final String UNAVAILABLE = "unavailable";

  /** Normaliza los textos para que nunca sean null. */
  public ChatTurn {
    role = lower(role);
    content = orEmpty(content);
    outcome = lowerOrNull(outcome);
  }

  private static String lower(String value) {
    return value == null ? "" : value.strip().toLowerCase(Locale.ROOT);
  }

  private static String orEmpty(String value) {
    return value == null ? "" : value;
  }

  private static String lowerOrNull(String value) {
    return value == null ? null : value.strip().toLowerCase(Locale.ROOT);
  }

  /**
   * Indica si el turno es del alumno.
   *
   * @return true si el rol es student
   */
  public boolean isStudent() {
    return STUDENT.equals(role);
  }

  /**
   * Indica si el turno es del tutor.
   *
   * @return true si el rol es tutor
   */
  public boolean isTutor() {
    return TUTOR.equals(role);
  }

  /**
   * Indica si el tutor bloqueó este turno.
   *
   * @return true si el resultado es blocked
   */
  public boolean isBlocked() {
    return BLOCKED.equals(outcome);
  }

  /**
   * Indica si el turno cuenta como evidencia. Sin resultado (eventos
   * antiguos) cuenta como utilizable.
   *
   * @return false solo si el resultado es unavailable
   */
  public boolean isUsable() {
    return !UNAVAILABLE.equals(outcome);
  }
}
