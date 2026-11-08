package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor.CallContext;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor.FailureObservation;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor.NonTransient;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor.Spec;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor.Timeout;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor.Transient;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog.Outcome;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.InvocationFailurePolicy.Availability;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.InvocationFailurePolicy.Action;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.InvocationFailurePolicy.Decision;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.InvocationFailurePolicy.NextConstraint;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.InvocationFailurePolicy.Signal;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import java.time.Duration;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;

/** Perfil interno de ejecución de TUTOR, sin selección ni routing. */
final class TutorGatewayExecution {
  /** Ejecución concreta y registros existentes del Gateway. */
  private final GatewayExecutor executor;
  /** Configuración existente, sin retries nuevos. */
  private final GatewayPolicy policy;
  /** Breakers existentes compartidos con el perfil legacy. */
  private final ProviderBreakers breakers;
  /** Matriz pura que no modifica la clasificación del SPI. */
  private final InvocationFailurePolicy failurePolicy;
  /** Decisor inyectable para tests del contrato RETRY_SAME. */
  private final Function<GatewayFailureSignal, Decision> decisionFunction;
  /** Espera del backoff existente. */
  private final Sleeper sleeper;

  /** Espera inyectable para comprobar backoff sin dormir en tests. */
  @FunctionalInterface
  interface Sleeper {
    /** @param millis espera en milisegundos
     * @throws InterruptedException cancelación del hilo llamador */
    void sleep(long millis) throws InterruptedException;
  }

  /** @param executorParam executor dueño del intento concreto
   * @param policyParam configuración existente
   * @param breakersParam breakers existentes */
  TutorGatewayExecution(GatewayExecutor executorParam, GatewayPolicy policyParam, ProviderBreakers breakersParam) {
    executor = executorParam;
    policy = policyParam;
    breakers = breakersParam;
    failurePolicy = new InvocationFailurePolicy();
    decisionFunction = facts -> failurePolicy.decide(ModelFunction.TUTOR,
        facts.signal(), facts.failure());
    sleeper = Thread::sleep;
  }

  /** Constructor de test para observar RETRY_SAME sin activarlo en producción.
   * @param executorParam executor del intento
   * @param policyParam política de backoff
   * @param breakersParam breakers existentes
   * @param decider matriz simulada de decisión
   * @param sleeperParam espera controlada */
  TutorGatewayExecution(GatewayExecutor executorParam, GatewayPolicy policyParam,
      ProviderBreakers breakersParam, Function<GatewayFailureSignal, Decision> decider,
      Sleeper sleeperParam) {
    executor = executorParam;
    policy = policyParam;
    breakers = breakersParam;
    failurePolicy = new InvocationFailurePolicy();
    decisionFunction = decider;
    sleeper = sleeperParam;
  }

  /** @param <T> tipo del resultado
   * @param spec candidato TUTOR concreto
   * @param observer hechos seguros en el hilo llamador
   * @return resultado validado o error público compatible */
  <T> T run(Spec<T> spec, Consumer<FailureObservation> observer) {
    return run(spec, observer, null);
  }

  <T> T run(Spec<T> spec, Consumer<FailureObservation> observer, TutorOperation operation) {
    if (operation == null) {
      return runSingle(spec, observer, null);
    }
    var last = new AtomicReference<FailureObservation>();
    while (true) {
      last.set(null);
      try {
        return runSingle(spec, observation -> {
          last.set(observation);
          observer.accept(observation);
        }, operation);
      } catch (RuntimeException failure) {
        if (last.get() == null || last.get().decision().action() != Action.RETRY_SAME
            || !operation.canWait(policy.backoff())) {
          throw failure;
        }
        try {
          sleeper.sleep(policy.backoff().toMillis());
        } catch (InterruptedException interrupted) {
          Thread.currentThread().interrupt();
          observer.accept(observe(interrupted, operation.attempts()));
          throw cancelled(spec, failure, interrupted);
        }
      }
    }
  }

  private RuntimeException cancelled(Spec<?> spec, RuntimeException failure,
      InterruptedException interrupted) {
    var result = new ModelUnavailableException(spec.failureMessage() + " (interrumpida)", failure);
    result.addSuppressed(interrupted);
    return result;
  }

  private <T> T runSingle(Spec<T> spec, Consumer<FailureObservation> observer,
      TutorOperation operation) {
    Objects.requireNonNull(observer, "observer");
    if (spec.function() != ModelFunction.TUTOR) {
      throw new IllegalArgumentException("El perfil TUTOR solo admite la función TUTOR");
    }
    if (operation != null && spec.timedCall() == null) {
      throw new IllegalArgumentException("La ejecución contextual de TUTOR requiere timedCall");
    }
    String provider = spec.provider() == null ? "" : spec.provider().toLowerCase(Locale.ROOT);
    var ctx = new CallContext(policy.breakerEnabled() ? breakers.of(spec.target().breakerKey()) : null,
        new GatewayExecutor.Endpoint(provider, spec.credentialId()), spec.function(), System.nanoTime(),
        new AtomicBoolean(), spec.attribution());
    if (Thread.currentThread().isInterrupted()) {
      var cancelled = new ModelUnavailableException(spec.failureMessage() + " (interrumpida)", new InterruptedException());
      executor.recordOutcome(ctx, spec.model(), 0, Outcome.PROVIDER_ERROR, spec.inputTokens(), 0, 0);
      observer.accept(observe(cancelled, 0));
      throw cancelled;
    }
    if (operation != null && !operation.canAttempt()) {
      throw exhausted(spec, observer, operation);
    }
    var permit = admit(spec, ctx, observer);
    try {
      return invokeAdmitted(spec, ctx, observer, operation);
    } finally {
      permit.close();
    }
  }

  private GatewayBudget.Permit admit(Spec<?> spec, CallContext ctx, Consumer<FailureObservation> observer) {
    GatewayBudget.Permit permit = null;
    try {
      permit = executor.checkBudget(spec, ctx);
      executor.checkBreaker(spec, ctx);
      return permit;
    } catch (RuntimeException rejected) {
      if (permit != null) {
        permit.close();
      }
      observer.accept(observe(rejected, 0));
      throw rejected;
    }
  }

  private <T> T invokeAdmitted(Spec<T> spec, CallContext ctx, Consumer<FailureObservation> observer,
      TutorOperation operation) {
    boolean recoveryProbe = RecoveryObservation.isProbe(ctx.breaker());
    Duration effective = operation == null ? null : operation.startAttempt(spec.timeout());
    if (operation != null && effective.isZero()) {
      finish(ctx, Availability.IGNORE, null);
      throw exhausted(spec, observer, operation);
    }
    try {
      int attempt = operation == null ? 1 : operation.attempts();
      T result = executor.attemptOnce(spec, ctx, attempt, effective, operation);
      RecoveryObservation.succeeded(operation, recoveryProbe);
      return result;
    } catch (RuntimeException failure) {
      throw failure(spec, ctx, failure, observer, operation);
    } finally {
      finish(ctx, Availability.IGNORE, null);
    }
  }

  private RuntimeException failure(
      Spec<?> spec, CallContext ctx, RuntimeException failure, Consumer<FailureObservation> observer,
      TutorOperation operation) {
    int attempt = operation == null ? 1 : operation.attempts();
    var original = observe(failure, attempt);
    // Timeout tipado del proveedor con el reloj global en cero:
    // es el mismo timeout, no un fallo para probar otro candidato.
    boolean timedOut = failure instanceof Timeout
        || original.facts().failure().category() == ProviderFailureCategory.TIMEOUT;
    boolean deadlineExhausted = original.facts().signal() == Signal.DEADLINE_EXHAUSTED
        || operation != null && operation.remaining().isZero() && timedOut;
    var observation = deadlineExhausted
        ? new FailureObservation(GatewayFailureSignal.gateway(Signal.DEADLINE_EXHAUSTED),
            new Decision(Action.STOP, NextConstraint.ELIGIBLE,
                ctx.finished().get() ? Availability.RESPONDED : Availability.FAILURE), attempt)
        : original;
    observation = ignoredByBreaker(observation, ctx.endpoint().dispatch().preparing(),
        cutByReserve(timedOut, deadlineExhausted, operation));
    if (!ctx.finished().get()) {
      finish(ctx, observation.decision().availability(), failure);
      executor.recordOutcome(ctx, spec.model(), executor.elapsed(ctx.started()),
          deadlineExhausted || failure instanceof Timeout ? Outcome.TIMEOUT
              : GatewayCallFailure.failureOutcome(failure),
          spec.inputTokens(), 0, attempt);
    }
    observer.accept(observation);
    if (deadlineExhausted) {
      return spec.timeoutFactory().apply(spec.timeoutMessage());
    }
    return switch (failure) {
      case Timeout ignored -> spec.timeoutFactory().apply(spec.timeoutMessage());
      case NonTransient definitive -> definitive.getCause();
      case Transient ignored -> new ModelUnavailableException(spec.failureMessage(), failure);
      default -> failure;
    };
  }

  // Cortado antes por la reserva del siguiente candidato, no por el plazo.
  private static boolean cutByReserve(boolean timedOut, boolean deadlineExhausted, TutorOperation operation) {
    return timedOut && !deadlineExhausted && operation != null && operation.attemptCutByReserve();
  }

  // Al breaker no le cuenta un fallo previo al despacho ni un corte por la reserva.
  private static FailureObservation ignoredByBreaker(
      FailureObservation observation, boolean preparing, boolean cutByReserve) {
    if (!preparing && !cutByReserve) {
      return observation;
    }
    return new FailureObservation(observation.facts(),
        new Decision(observation.decision().action(), observation.decision().nextConstraint(), Availability.IGNORE),
        observation.attempts(), preparing);
  }

  private RuntimeException exhausted(Spec<?> spec, Consumer<FailureObservation> observer,
      TutorOperation operation) {
    Signal signal = operation.remaining().isZero()
        ? Signal.DEADLINE_EXHAUSTED : Signal.ATTEMPT_LIMIT_EXHAUSTED;
    observer.accept(exhaustedObservation(signal, operation.attempts()));
    return new ModelTimeoutException(spec.timeoutMessage());
  }

  private FailureObservation exhaustedObservation(Signal signal, int attempts) {
    var facts = GatewayFailureSignal.gateway(signal);
    return new FailureObservation(facts,
        decisionFunction.apply(facts), attempts);
  }

  private FailureObservation observe(Throwable failure, int attempts) {
    var facts = GatewayFailureSignal.from(failure);
    var decision = decisionFunction.apply(facts);
    return new FailureObservation(facts, decision, attempts);
  }

  private void finish(CallContext ctx, Availability availability, Throwable failure) {
    if (ctx.finished().compareAndSet(false, true) && ctx.breaker() != null) {
      long latency = executor.elapsed(ctx.started());
      if (availability == Availability.FAILURE) {
        ctx.breaker().onError(latency, TimeUnit.MILLISECONDS, failure);
      } else if (availability == Availability.RESPONDED) {
        ctx.breaker().onSuccess(latency, TimeUnit.MILLISECONDS);
      } else {
        ctx.breaker().releasePermission();
      }
    }
  }
}
