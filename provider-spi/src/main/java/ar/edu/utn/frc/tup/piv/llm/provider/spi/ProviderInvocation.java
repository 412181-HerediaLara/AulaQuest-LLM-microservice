package ar.edu.utn.frc.tup.piv.llm.provider.spi;

import java.time.Duration;
import java.util.function.Supplier;

public record ProviderInvocation(
    String modelId, String prompt, InferenceSettings settings, Duration timeout,
    Supplier<Duration> remainingTime, boolean providerRetriesAllowed, DecisionRequest decision) {

  /** Construye una invocación sin plazo agregado.
   * Conserva el comportamiento legacy. */
  public ProviderInvocation(String modelIdParam, String promptParam, InferenceSettings settingsParam,
      Duration timeoutParam) {
    this(modelIdParam, promptParam, settingsParam, timeoutParam, null, true, null);
  }

  /** Construye una invocación con plazo agregado y defaults legacy del provider. */
  public ProviderInvocation(String modelIdParam, String promptParam, InferenceSettings settingsParam,
      Duration timeoutParam, Supplier<Duration> remainingTimeParam) {
    this(modelIdParam, promptParam, settingsParam, timeoutParam, remainingTimeParam, true, null);
  }

  /** Construye una invocación con plazo agregado, retries y sin decisión. */
  public ProviderInvocation(String modelIdParam, String promptParam, InferenceSettings settingsParam,
      Duration timeoutParam, Supplier<Duration> remainingTimeParam, boolean providerRetriesAllowedParam) {
    this(modelIdParam, promptParam, settingsParam, timeoutParam, remainingTimeParam,
        providerRetriesAllowedParam, null);
  }

  /** @return timeout positivo revalidado justo antes de invocar el SDK */
  public Duration effectiveTimeout() {
    Duration remaining = remainingTime == null ? timeout : remainingTime.get();
    if (remaining == null || remaining.toMillis() < 1) {
      throw new InvocationDeadlineExceededException();
    }
    return remaining.compareTo(timeout) < 0 ? remaining : timeout;
  }

  /** Crea una copia de esta invocación con la pregunta de decisión indicada.
   * @param decisionParam pregunta de decisión a adjuntar
   * @return nuevo {@code ProviderInvocation} con {@code decision = decisionParam} */
  public ProviderInvocation withDecision(DecisionRequest decisionParam) {
    return new ProviderInvocation(modelId, prompt, settings, timeout, remainingTime,
        providerRetriesAllowed, decisionParam);
  }
}
