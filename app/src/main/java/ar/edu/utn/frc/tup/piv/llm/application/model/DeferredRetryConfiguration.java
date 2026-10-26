package ar.edu.utn.frc.tup.piv.llm.application.model;

import java.time.Duration;

/** Persisted retry limits for deferred evaluations.
 * @param maxRetries retries allowed per attempt
 * @param backoffBase base exponential backoff
 * @param backoffMaximum backoff ceiling
 */
public record DeferredRetryConfiguration(
    int maxRetries, Duration backoffBase, Duration backoffMaximum) {
  /** Maximum exponent applied to the exponential backoff. */
  private static final int MAX_BACKOFF_EXPONENT = 16;

  /** Calculates bounded exponential delay.
   * @param retryCount completed retries
   * @return delay before the next retry
   */
  public Duration delayAfter(int retryCount) {
    long exponent = Math.min(Math.max(0, retryCount), MAX_BACKOFF_EXPONENT);
    Duration delay = backoffBase.multipliedBy(1L << exponent);
    return delay.compareTo(backoffMaximum) > 0 ? backoffMaximum : delay;
  }
}
