package ar.edu.utn.frc.tup.piv.llm.application.service.openanswer;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.OperationDeadline;
import java.time.Duration;
import java.util.function.LongSupplier;

/** Plazo de todo el camino con IA de una corrección (LLM-EP12-H02): la
 * similitud y el juez lo comparten, así que el juez solo tiene lo que dejó la
 * similitud. Es el mismo contrato que el plazo de la cadena del tutor
 * ({@link OperationDeadline}), sin sus contadores de candidatos e intentos. */
final class AiPathDeadline implements OperationDeadline {

  /** Conversión de nanos a milisegundos. */
  private static final long NANOS_PER_MILLI = 1_000_000L;

  /** Reloj monotónico. */
  private final LongSupplier ticker;

  /** Inicio del camino con IA, en nanos del reloj. */
  private final long started;

  /** Plazo total, en nanos. */
  private final long totalNanos;

  private AiPathDeadline(Duration total, LongSupplier tickerParam) {
    this.ticker = tickerParam;
    this.started = tickerParam.getAsLong();
    this.totalNanos = total.toNanos();
  }

  /** @param total plazo de todo el camino
   * @param ticker reloj monotónico, en nanos
   * @return el plazo, corriendo desde ahora */
  static AiPathDeadline start(Duration total, LongSupplier ticker) {
    return new AiPathDeadline(total, ticker);
  }

  /** @return milisegundos completos que quedan, nunca negativos */
  @Override
  public Duration remaining() {
    long elapsed = Math.max(0L, ticker.getAsLong() - started);
    return Duration.ofMillis(Math.max(0L, (totalNanos - elapsed) / NANOS_PER_MILLI));
  }
}
