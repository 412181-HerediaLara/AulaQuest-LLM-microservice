package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor.CallContext;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor.NonTransient;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor.Spec;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor.Timeout;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor.Transient;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog.Outcome;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** Ejecuta la ruta legacy con sus retries y backoff originales. */
final class LegacyGatewayExecution {
  /** Executor común de intentos. */
  private final GatewayExecutor executor;
  /** Política legacy. */
  private final GatewayPolicy policy;
  /** Breakers compartidos. */
  private final ProviderBreakers breakers;

  /** @param executorParam executor común
   * @param policyParam política legacy
   * @param breakersParam breakers existentes */
  LegacyGatewayExecution(GatewayExecutor executorParam, GatewayPolicy policyParam,
      ProviderBreakers breakersParam) {
    executor = executorParam;
    policy = policyParam;
    breakers = breakersParam;
  }

  /** @param <T> tipo del resultado
   * @param spec llamada legacy
   * @return resultado validado */
  <T> T run(Spec<T> spec) {
    String provider = spec.provider() == null ? "" : spec.provider().toLowerCase(Locale.ROOT);
    var ctx = new CallContext(policy.breakerEnabled() ? breakers.of(provider) : null,
        provider, spec.function(), System.nanoTime(), new AtomicBoolean());
    executor.checkBudget(spec, ctx);
    executor.checkBreaker(spec, ctx);

    int maxAttempts = spec.retry() ? policy.maxAttempts() : 1;
    RuntimeException last = null;
    boolean timedOut = false;
    int attempt = 0;
    while (attempt < maxAttempts) {
      attempt++;
      try {
        return executor.attemptOnce(spec, ctx, attempt);
      } catch (Timeout timeout) {
        timedOut = true;
        last = timeout;
      } catch (NonTransient failure) {
        RuntimeException cause = failure.getCause();
        cause.addSuppressed(failure);
        releasePermission(ctx);
        recordProviderError(spec, ctx, attempt);
        throw cause;
      } catch (Transient failure) {
        timedOut = false;
        last = failure;
      }
      if (attempt < maxAttempts) {
        pause();
      }
    }
    throw failAfterRetries(spec, ctx, timedOut, last, attempt);
  }

  private RuntimeException failAfterRetries(Spec<?> spec, CallContext ctx,
      boolean timedOut, RuntimeException last, int attempt) {
    if (ctx.breaker() != null) {
      ctx.breaker().onError(executor.elapsed(ctx.started()), TimeUnit.MILLISECONDS, last);
    }
    executor.recordOutcome(
        spec,
        ctx,
        spec.model(),
        new GatewayUsageLog.CallMetrics(
            executor.elapsed(ctx.started()),
            timedOut ? Outcome.TIMEOUT : Outcome.PROVIDER_ERROR,
            spec.inputTokens(),
            0,
            attempt));
    if (timedOut) {
      return spec.timeoutFactory().apply(spec.timeoutMessage());
    }
    return new IllegalStateException(spec.failureMessage(), last);
  }

  private void recordProviderError(Spec<?> spec, CallContext ctx, int attempt) {
    executor.recordOutcome(
        spec,
        ctx,
        spec.model(),
        new GatewayUsageLog.CallMetrics(
            executor.elapsed(ctx.started()), Outcome.PROVIDER_ERROR, spec.inputTokens(), 0, attempt));
  }

  private void releasePermission(CallContext ctx) {
    if (ctx.breaker() != null) {
      ctx.breaker().releasePermission();
    }
  }

  private void pause() {
    if (policy.backoff().isZero()) {
      return;
    }
    try {
      Thread.sleep(policy.backoff().toMillis());
    } catch (InterruptedException exception) {
      Thread.currentThread().interrupt();
    }
  }
}
