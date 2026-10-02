package ar.edu.utn.frc.tup.piv.llm.provider.spi;

import java.time.Duration;
import java.util.function.Supplier;

public record ProviderInvocation(
    String modelId, String prompt, InferenceSettings settings, Duration timeout,
    Supplier<Duration> remainingTime) {
  /** Construye una invocación sin plazo agregado, conservando el comportamiento legacy. */
  public ProviderInvocation(String modelId, String prompt, InferenceSettings settings, Duration timeout) {
    this(modelId, prompt, settings, timeout, null);
  }

  /** @return timeout positivo revalidado justo antes de invocar el SDK */
  public Duration effectiveTimeout() {
    Duration remaining = remainingTime == null ? timeout : remainingTime.get();
    if (remaining == null || remaining.toMillis() < 1) {
      throw new IllegalStateException("Se agotó el plazo de inferencia");
    }
    return remaining.compareTo(timeout) < 0 ? remaining : timeout;
  }
}
