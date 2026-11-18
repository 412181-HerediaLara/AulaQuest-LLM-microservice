package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import java.time.Duration;
import java.time.Instant;

/** Espera entre reintentos tras un timeout del proveedor. Un timeout suele ser
 * una ventana de lentitud, no una falla suelta: se espera más que ante un 429
 * (5, 15 y 45 s con el primer valor por defecto). Si esa espera no entra en lo
 * que queda del tope de tiempo de la corrida, no se usa y rige la de siempre.
 * @param firstWait primera espera; cero o negativa la desactiva */
record TimeoutWaitPolicy(Duration firstWait) {
  /** Longest single wait after a provider timeout. */
  private static final Duration MAX_WAIT = Duration.ofSeconds(45);
  /** Each retry waits this many times the last one. */
  private static final long FACTOR = 3L;
  /** Triplings after which the wait is already capped. */
  private static final int MAX_STEPS = 4;

  /** @param failure falla del proveedor
   * @return true si el proveedor no respondió a tiempo */
  static boolean isTimeout(ProviderException failure) {
    return failure.metadata().category() == ProviderFailureCategory.TIMEOUT;
  }

  /** @param usual espera de siempre
   * @param attempt reintento, desde 0
   * @param deadline fin del tope de tiempo de la corrida, o nulo
   * @return la espera de timeout si entra en el tope; si no, la de siempre */
  Duration waitOr(Duration usual, int attempt, Instant deadline) {
    if (firstWait.isZero() || firstWait.isNegative()) {
      return usual;
    }
    Duration wait = firstWait.multipliedBy((long) Math.pow(FACTOR, Math.min(attempt, MAX_STEPS)));
    if (wait.compareTo(MAX_WAIT) > 0) {
      wait = MAX_WAIT;
    }
    boolean fits = deadline == null || Instant.now().plus(wait).isBefore(deadline);
    return fits ? wait : usual;
  }
}
