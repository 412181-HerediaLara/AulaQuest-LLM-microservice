package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.OperationDeadline;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor.CallContext;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor.NonTransient;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor.Spec;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor.Timeout;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor.Transient;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog.Outcome;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelUnavailableException;
import java.time.Duration;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** Ejecuta la ruta legacy con sus retries y backoff originales. */
final class LegacyGatewayExecution {
  /** Con plazo, lo mínimo que tiene que quedar para lanzar un intento: uno más
   * corto vence seguro y solo deja una llamada perdida en el registro. */
  static final Duration MIN_ATTEMPT_TIME = Duration.ofMillis(100);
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
    var permit = executor.checkBudget(spec, ctx);
    try {
      executor.checkBreaker(spec, ctx);
      return runAttempts(spec, deadline, ctx);
    } finally {
      permit.close();
    }
  }

  private <T> T runAttempts(Spec<T> spec, OperationDeadline deadline, CallContext ctx) {
    int maxAttempts = spec.retry() ? policy.maxAttempts() : 1;
    RuntimeException last = null;
    boolean timedOut = false;
    // Algún intento falló por el proveedor (error o timeout con el tope
    // completo).
    boolean providerFailed = false;
    int attempt = 0;
    while (attempt < maxAttempts) {
      attempt++;
      Duration left = attemptTimeout(spec, deadline);
      try {
        return stopIfTooLarge(spec, ctx, attempt, left);
      } catch (Timeout timeout) {
        timedOut = true;
        // Un intento acortado por el plazo no prueba que el proveedor esté
        // caído;
        // uno con el tope completo sí, aunque el último se haya acortado.
        providerFailed |= !shortened(spec, left);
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
        providerFailed = true;
        last = failure;
      }
      if (attempt >= maxAttempts || !waitForRetry(deadline)) {
        break;
      }
    }
    throw failAfterRetries(spec, ctx, new Ending(timedOut, !providerFailed, last), attempt);
  }

  // Sin tiempo para un intento no se pide permiso al breaker, no se llama al
  // proveedor y no queda fila en el registro: no hubo llamada que contar.
  private static void requireTimeLeft(Spec<?> spec, OperationDeadline deadline) {
    if (!hasTimeForAnAttempt(deadline)) {
      throw spec.timeoutFactory().apply(spec.timeoutMessage());
    }
  }

  private static boolean hasTimeForAnAttempt(OperationDeadline deadline) {
    return deadline == null || deadline.remaining().compareTo(MIN_ATTEMPT_TIME) >= 0;
  }

  // Cómo terminaron los intentos: timeout o falla, si todos los timeouts fueron
  // cortes del plazo sin ninguna falla del proveedor, y la última falla.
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

  // Otro intento solo si el plazo deja tiempo para el backoff y un intento y,
  // después de esperarlo, todavía alcanza: un backoff que se pasó no llama
  // sin tiempo.
  private boolean waitForRetry(OperationDeadline deadline) {
    if (deadline != null
        && deadline.remaining().compareTo(policy.backoff().plus(MIN_ATTEMPT_TIME)) < 0) {
      return false;
    }
    pause();
    return hasTimeForAnAttempt(deadline);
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
    return new ModelUnavailableException(spec.failureMessage(), ending.last());
  }

  private <T> T stopIfTooLarge(Spec<T> spec, CallContext ctx, int attempt, Duration left) {
    try {
      return attempt(spec, ctx, attempt, left);
    } catch (Transient failure) {
      if (GatewayCallFailure.isRequestTooLarge(failure)) {
        throw tooLarge(spec, ctx, failure, attempt);
      }
      throw failure;
    }
  }

  // A size rejection repeats for the same bytes: no retry and no breaker
  // error. Same public exception as any failed call; the category stays in
  // the cause chain for callers that classify it.
  private RuntimeException tooLarge(Spec<?> spec, CallContext ctx, Transient failure, int attempt) {
    releasePermission(ctx);
    executor.recordOutcome(ctx, spec.model(), executor.elapsed(ctx.started()),
        Outcome.REQUEST_TOO_LARGE, spec.inputTokens(), 0, attempt);
    return new ModelUnavailableException(spec.failureMessage(), failure);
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
