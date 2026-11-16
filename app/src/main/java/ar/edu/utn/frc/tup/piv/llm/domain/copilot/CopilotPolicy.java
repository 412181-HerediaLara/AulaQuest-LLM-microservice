package ar.edu.utn.frc.tup.piv.llm.domain.copilot;

import java.time.Duration;
import java.time.Instant;

/**
 * Límites del copiloto (diseño K1 §8). Son los únicos lugares donde viven estos
 * valores: el resto del código los consulta desde aquí.
 */
public final class CopilotPolicy {

  /** Turnos que consumen el límite de mensajes con modelo por sesión. */
  public static final int MAX_MESSAGE_TURNS_PER_SESSION = 40;
  /** Largo máximo del mensaje del docente, en caracteres. */
  public static final int MAX_MESSAGE_CHARS = 2000;
  /** Vida de una sesión desde su último cambio. */
  public static final Duration SESSION_LIFETIME = Duration.ofDays(30);
  /** Cantidad de turnos que devuelve la sesión al consultarla. */
  public static final int RECENT_TURNS_IN_VIEW = 20;

  private CopilotPolicy() {
  }

  /**
   * @param now instante del último cambio
   * @return vencimiento de la sesión a partir de ese instante
   */
  public static Instant expiresAfter(Instant now) {
    return now.plus(SESSION_LIFETIME);
  }

  /**
   * @param turnCount mensajes con modelo ya consumidos
   * @return {@code true} si la sesión alcanzó el límite
   */
  public static boolean messageLimitReached(int turnCount) {
    return turnCount >= MAX_MESSAGE_TURNS_PER_SESSION;
  }
}
