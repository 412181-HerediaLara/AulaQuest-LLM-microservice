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
    requireTimeLeft(spec, deadline);
    executor.checkBudget(spec, ctx);
    executor.checkBreaker(spec, ctx);

    int maxAttempts = spec.retry() ? policy.maxAttempts() : 1;
    RuntimeException last = null;
    boolean timedOut = false;
    boolean cutByDeadline = false;
    boolean fullTimeout = false;
    int attempt = 0;
    while (attempt < maxAttempts) {
      attempt++;
      Duration left = attemptTimeout(spec, deadline);
      try {
        return attempt(spec, ctx, attempt, left);
      } catch (Timeout timeout) {
        timedOut = true;
        // El intento se acortó por el plazo: no prueba que el proveedor esté caído.
        cutByDeadline = shortened(spec, left);
        // Uno que venció con el tope completo sí lo prueba, aunque después otro
        // lo haya cortado el plazo.
        fullTimeout |= !cutByDeadline;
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
    throw failAfterRetries(
        spec, ctx, new Ending(timedOut, cutByDeadline && !fullTimeout, last), attempt);
  }

  // Sin tiempo no se pide permiso al breaker, no se llama al proveedor y no
  // queda fila en el registro: no hubo llamada que contar.
  private static void requireTimeLeft(Spec<?> spec, OperationDeadline deadline) {
    if (deadline != null && deadline.remaining().isZero()) {
      throw spec.timeoutFactory().apply(spec.timeoutMessage());
    }
  }

  // Cómo terminaron los intentos: timeout o falla, si solo los cortó el plazo
  // (ninguno venció con el tope completo), y la última falla.
  private record Ending(boolean timedOut, boolean cutByDeadline, RuntimeException last) { }

  // Cada intento espera a lo sumo lo que queda del plazo; sin plazo, null.
  private static Duration attemptTimeout(Spec<?> spec, OperationDeadline deadline) {
    if (deadline == null) {
      return null;
    }
    Duration left = deadline.remaining();
    return left.compareTo(spec.timeout()) < 0 ? left : spec.timeout();
  }

  // Si el plazo dejó al intento menos que su tope.
  private static boolean shortened(Spec<?> spec, Duration left) {
    return left != null && left.compareTo(spec.timeout()) < 0;
  }

  // Con timedCall, el proveedor recibe el tiempo del intento, como en el
  // tutor; sin él (embeddings), se acota solo la espera del Gateway.
  private <T> T attempt(Spec<T> spec, CallContext ctx, int attempt, Duration left) {
    if (left == null) {
      return executor.attemptOnce(spec, ctx, attempt);
    }
    if (spec.timedCall() != null) {
      return executor.attemptOnce(spec, ctx, attempt, left);
    }
    return executor.attemptOnce(shortened(spec, left) ? spec.withTimeout(left) : spec, ctx, attempt);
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

  private RuntimeException failAfterRetries(Spec<?> spec, CallContext ctx, Ending ending,
      int attempt) {
    boolean timedOut = ending.timedOut();
    if (ctx.breaker() != null) {
      // Un corte del plazo de la operación tampoco cuenta como falla del
      // proveedor, como en el tutor: el breaker es compartido entre funciones.
      if (ctx.endpoint().dispatch().preparing() || timedOut && ending.cutByDeadline()) {
        ctx.breaker().releasePermission();
      } else {
        ctx.breaker().onError(executor.elapsed(ctx.started()), TimeUnit.MILLISECONDS, ending.last());
      }
    }
    executor.recordOutcome(ctx, spec.model(), executor.elapsed(ctx.started()),
        timedOut ? Outcome.TIMEOUT : Outcome.PROVIDER_ERROR, spec.inputTokens(), 0, attempt);
    if (timedOut) {
      return spec.timeoutFactory().apply(spec.timeoutMessage());
    }
    return new IllegalStateException(spec.failureMessage(), ending.last());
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
