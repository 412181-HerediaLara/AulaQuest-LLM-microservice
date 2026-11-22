package ar.edu.utn.frc.tup.piv.llm.harness;

/**
 * Estadística del arnés de medición de calibración (WS-J). Solo cálculo puro, sin I/O.
 *
 * <p>La meta es "como mucho 3 % de calibraciones fallidas". Con {@code failures} fallas en
 * {@code runs} corridas, se reporta la cota superior de Clopper-Pearson al 95 %: si la cota es
 * menor o igual a 3 %, la meta queda demostrada con esa muestra (100 corridas sin fallas, o 160
 * con a lo sumo una).
 */
public final class HarnessStatistics {

  /** Meta del proyecto: fracción máxima de calibraciones fallidas. */
  public static final double TARGET_RATE = 0.03;

  /** Nivel de confianza de la cota superior (una cola, 95 %). */
  private static final double ALPHA = 0.05;

  private HarnessStatistics() {
  }

  /**
   * Cota superior de Clopper-Pearson, una cola al 95 %, para la tasa de fallas.
   *
   * @param failures fallas observadas, entre 0 y {@code runs}
   * @param runs corridas totales, mayor que cero
   * @return cota superior de la tasa de falla real
   */
  public static double upperBound95(int failures, int runs) {
    if (runs <= 0) {
      throw new IllegalArgumentException("runs debe ser mayor que cero");
    }
    if (failures < 0 || failures > runs) {
      throw new IllegalArgumentException("failures debe estar entre 0 y runs");
    }
    if (failures == runs) {
      return 1.0;
    }
    // P(X <= k | n, p) decrece con p. Buscamos p con esa probabilidad igual a alpha.
    double low = 0.0;
    double high = 1.0;
    for (int i = 0; i < 200; i++) {
      double mid = (low + high) / 2;
      if (binomialCdf(failures, runs, mid) > ALPHA) {
        low = mid;
      } else {
        high = mid;
      }
    }
    return (low + high) / 2;
  }

  /**
   * Corridas sin falla necesarias para que la cota superior quede por debajo de la meta.
   *
   * @return cantidad mínima de corridas con cero fallas
   */
  public static int minimumRunsWithoutFailure() {
    return (int) Math.ceil(Math.log(ALPHA) / Math.log(1 - TARGET_RATE));
  }

  /**
   * Probabilidad acumulada P(X &lt;= k) para una binomial(n, p), calculada en log para evitar
   * desbordes con n grande.
   */
  static double binomialCdf(int k, int n, double p) {
    if (p <= 0.0) {
      return 1.0;
    }
    if (p >= 1.0) {
      return k >= n ? 1.0 : 0.0;
    }
    double total = 0.0;
    double logP = Math.log(p);
    double logQ = Math.log1p(-p);
    double logChoose = 0.0;
    for (int i = 0; i <= k; i++) {
      if (i > 0) {
        logChoose += Math.log(n - i + 1) - Math.log(i);
      }
      total += Math.exp(logChoose + i * logP + (n - i) * logQ);
    }
    return Math.min(1.0, total);
  }
}
