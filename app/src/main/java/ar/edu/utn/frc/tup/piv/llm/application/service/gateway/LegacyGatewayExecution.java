package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.OperationDeadline;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor.CallContext;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor.NonTransient;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor.Spec;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor.Timeout;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor.Transient;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog.Outcome;
import java.time.Duration;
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
    return run(spec, null);
  }

  /** @param <T> tipo del resultado
   * @param spec llamada legacy
   * @param deadline tiempo restante de la operación, o {@code null} si no hay
   * @return resultado validado */
  <T> T run(Spec<T> spec, OperationDeadline deadline) {
    String provider = spec.provider() == null ? "" : spec.provider().toLowerCase(Locale.ROOT);
    var ctx = new CallContext(policy.breakerEnabled() ? breakers.of(spec.target().breakerKey()) : null,
        new GatewayExecutor.Endpoint(provider, spec.credentialId()), spec.function(), System.nanoTime(),
        new AtomicBoolean(), spec.attribution());
    requireTimeLeft(spec, ctx, deadline);
    executor.checkBudget(spec, ctx);
    executor.checkBreaker(spec, ctx);

    int maxAttempts = spec.retry() ? policy.maxAttempts() : 1;
    RuntimeException last = null;
    boolean timedOut = false;
    int attempt = 0;
    while (attempt < maxAttempts) {
      attempt++;
      try {
        return executor.attemptOnce(bounded(spec, deadline), ctx, attempt);
      } catch (Timeout timeout) {
        timedOut = true;
        last = timeout;
      } catch (NonTransient failure) {
        RuntimeException cause = failure.getCause();
        cause.addSuppressed(failure);
        releasePermission(ctx);
        executor.recordOutcome(ctx, spec.model(), executor.elapsed(ctx.started()),
            GatewayCallFailure.failureOutcome(cause), spec.inputTokens(), 0, attempt);
        throw cause;
      } catch (Transient failure) {
        timedOut = false;
        last = failure;
      }
      if (attempt >= maxAttempts || !waitForRetry(deadline)) {
        break;
      }
    }
    throw failAfterRetries(spec, ctx, timedOut, last, attempt);
  }

  // Sin tiempo no se pide permiso al breaker ni se llama al proveedor.
  private void requireTimeLeft(Spec<?> spec, CallContext ctx, OperationDeadline deadline) {
    if (deadline != null && deadline.remaining().isZero()) {
      executor.recordOutcome(ctx, spec.model(), 0, Outcome.TIMEOUT, spec.inputTokens(), 0, 0);
      throw spec.timeoutFactory().apply(spec.timeoutMessage());
    }
  }

  // Cada intento espera a lo sumo lo que queda del plazo.
  private static <T> Spec<T> bounded(Spec<T> spec, OperationDeadline deadline) {
    if (deadline == null) {
      return spec;
    }
    Duration left = deadline.remaining();
    return left.compareTo(spec.timeout()) < 0 ? spec.withTimeout(left) : spec;
  }

  // Otro intento solo si el plazo deja tiempo para el backoff y, después de
  // esperarlo, todavía queda algo: un backoff que se pasó no llama sin tiempo.
  private boolean waitForRetry(OperationDeadline deadline) {
    if (deadline != null && deadline.remaining().compareTo(policy.backoff().plusMillis(1)) < 0) {
      return false;
    }
    pause();
    return deadline == null || !deadline.remaining().isZero();
  }

  private RuntimeException failAfterRetries(Spec<?> spec, CallContext ctx,
      boolean timedOut, RuntimeException last, int attempt) {
    if (ctx.breaker() != null) {
      if (ctx.endpoint().dispatch().preparing()) {
        ctx.breaker().releasePermission();
      } else {
        ctx.breaker().onError(executor.elapsed(ctx.started()), TimeUnit.MILLISECONDS, last);
      }
    }
    executor.recordOutcome(ctx, spec.model(), executor.elapsed(ctx.started()),
        timedOut ? Outcome.TIMEOUT : Outcome.PROVIDER_ERROR, spec.inputTokens(), 0, attempt);
    if (timedOut) {
      return spec.timeoutFactory().apply(spec.timeoutMessage());
    }
    return new IllegalStateException(spec.failureMessage(), last);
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
