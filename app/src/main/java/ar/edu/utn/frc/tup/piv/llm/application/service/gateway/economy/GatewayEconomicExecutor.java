package ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.EconomicLedgerPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PhysicalAttemptPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayFailureSignal;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.InvocationFailurePolicy.Signal;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.LogicalOperation;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.PhysicalEvidence;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.TokenUsage;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import java.time.Duration;
import java.util.Objects;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Frontera interna sin conexión a funcionalidades externas. */
@Component
public final class GatewayEconomicExecutor {
  /** Conversión de latencia monotónica. */
  private static final long NANOS_PER_MILLI = 1_000_000;
  /** Máximo de lease soportado por el ledger existente. */
  private static final Duration MAX_LEASE = Duration.ofMinutes(5);
  /** Margen para persistir el cierre, sin extender operaciones expuestas. */
  private static final Duration CLOSING_MARGIN = Duration.ofSeconds(5);
  /** Ledger lógico interno. */
  private final EconomicLedgerPort ledger;
  /** Bitácora física única. */
  private final PhysicalAttemptPort physical;
  /** Diagnóstico, independiente de hechos financieros. */
  private final EconomicTelemetry telemetry;
  /** Observación opt-in, apagada por defecto. */
  private final boolean observationEnabled;
  /** Cobro real apagado por defecto y pendiente de aprobación. */
  private final boolean chargingEnabled;

  /** @param ledgerParam ledger propio
   * @param physicalParam bitácora canónica
   * @param telemetryParam métricas
   * @param observationParam habilitación técnica
   * @param chargingParam habilitación de cargos */
  public GatewayEconomicExecutor(EconomicLedgerPort ledgerParam, PhysicalAttemptPort physicalParam,
      EconomicTelemetry telemetryParam,
      @Value("${llm.gateway.economy.observation-enabled:false}") boolean observationParam,
      @Value("${llm.gateway.economy.charging-enabled:false}") boolean chargingParam) {
    this.ledger = ledgerParam;
    this.physical = physicalParam;
    this.telemetry = telemetryParam;
    this.observationEnabled = observationParam;
    this.chargingEnabled = chargingParam;
  }

  /** Reserva una intención explícita, sin decidir pagador ni tarifa.
   * @param operation comando de la futura integración
   * @param lease cota técnica
   * @return sesión, sin permiso de red en replay */
  public Session begin(LogicalOperation operation, Duration lease) {
    requireCharging();
    return new Session(operation, economic(EconomicTelemetry.Command.RESERVE, () -> ledger.reserve(operation, lease)));
  }

  /** Orquesta la cadena existente sin volver a preparar sus intentos.
   * @param <T> resultado funcional
   * @param operation intención explícita
   * @param timeout plazo global positivo, máximo 295 s; reserva 5 s adicionales para cierre
   * @param body selector y candidatos existentes
   * @return resultado confirmado una sola vez
   * @throws EconomicFailure MISSING_CONFIGURATION si el timeout es nulo, no positivo o supera 295 s */
  public <T> T executeOperation(LogicalOperation operation, Duration timeout, Supplier<T> body) {
    long started = System.nanoTime();
    if (timeout == null || timeout.isNegative() || timeout.isZero()
        || timeout.compareTo(MAX_LEASE.minus(CLOSING_MARGIN)) > 0) {
      throw new EconomicFailure(EconomicFailure.Reason.MISSING_CONFIGURATION);
    }
    var lease = timeout.plus(CLOSING_MARGIN);
    var reservation = begin(operation, lease);
    var remaining = timeout.minus(Duration.ofNanos(Math.max(0, System.nanoTime() - started)));
    var connected = new GatewayLogicalSession(ledger, reservation, telemetry, remaining);
    return GatewayPhysicalScope.protectedOperation(connected, () -> {
      try {
        T result = body.get();
        connected.confirm();
        return result;
      } catch (RuntimeException failure) {
        connected.abort(failure);
        throw failure;
      }
    });
  }

  /** Ejecuta un candidato del cargo lógico sin retries automáticos.
   * @param <T> resultado
   * @param session sesión reservada
   * @param attempt candidato
   * @param invocation controles existentes
   * @return resultado técnicamente válido y confirmado */
  public <T> T executeProtected(Session session, EconomicLedgerPort.Attempt attempt, EconomicInvocation<T> invocation) {
    requireCharging();
    var claim = session.reservation().claim();
    if (claim == null) {
      throw new EconomicFailure(EconomicFailure.Reason.ATTEMPT_IN_FLIGHT);
    }
    admit(invocation);
    requireFresh(economic(EconomicTelemetry.Command.AUTHORIZE, () -> ledger.authorize(claim, attempt)));
    T result = invoke(attempt, invocation);
    requireTime(invocation);
    economic(EconomicTelemetry.Command.CONFIRM, () -> {
      ledger.confirm(claim, attempt.id());
      return null;
    });
    return result;
  }

  /** Observa un intento sin liquidar saldo lógico.
   * @param <T> resultado
   * @param request identidad física
   * @param invocation controles existentes del Gateway
   * @return resultado técnico */
  public <T> T executeObserved(PhysicalAttemptPort.Request request, EconomicInvocation<T> invocation) {
    if (!observationEnabled) {
      throw new EconomicFailure(EconomicFailure.Reason.MISSING_CONFIGURATION);
    }
    admit(invocation);
    requireFresh(economic(EconomicTelemetry.Command.PREPARE, () -> physical.prepare(request)));
    T result = invoke(request.attempt(), invocation);
    requireTime(invocation);
    return result;
  }

  private <T> T invoke(EconomicLedgerPort.Attempt attempt, EconomicInvocation<T> invocation) {
    long start = System.nanoTime();
    T result;
    try {
      requireTime(invocation);
      result = invocation.callbacks().call().get();
    } catch (RuntimeException failure) {
      observe(attempt, new PhysicalEvidence(outcome(failure), TokenUsage.unknown(), elapsed(start)));
      throw failure;
    }
    TokenUsage usage = TokenUsage.unknown();
    try {
      usage = Objects.requireNonNull(invocation.callbacks().usage().apply(result), "usage");
      invocation.callbacks().validate().accept(result);
    } catch (RuntimeException invalid) {
      observe(attempt, new PhysicalEvidence(PhysicalEvidence.Outcome.INVALID, usage, elapsed(start)));
      throw invalid;
    }
    observe(attempt, new PhysicalEvidence(PhysicalEvidence.Outcome.VALID, usage, elapsed(start)));
    return result;
  }

  private void observe(EconomicLedgerPort.Attempt attempt, PhysicalEvidence evidence) {
    try {
      physical.record(attempt.id(), evidence);
    } catch (RuntimeException failure) {
      telemetry.persistence(true);
      throw failure;
    }
    telemetry.persistence(false);
    telemetry.physical(evidence, attempt.price());
  }

  private <T> T economic(EconomicTelemetry.Command command, Supplier<T> action) {
    try {
      return action.get();
    } catch (EconomicFailure failure) {
      telemetry.rejection(command, failure.reason());
      throw failure;
    }
  }

  private void requireCharging() {
    if (!observationEnabled || !chargingEnabled) {
      throw new EconomicFailure(EconomicFailure.Reason.MISSING_CONFIGURATION);
    }
  }

  private void requireFresh(boolean fresh) {
    telemetry.authorization(fresh);
    if (!fresh) {
      throw new EconomicFailure(EconomicFailure.Reason.ATTEMPT_IN_FLIGHT);
    }
  }

  private static <T> void admit(EconomicInvocation<T> invocation) {
    requireTime(invocation);
    invocation.callbacks().admit().run();
    requireTime(invocation);
  }

  private static <T> void requireTime(EconomicInvocation<T> invocation) {
    Duration remaining = invocation.deadline().remaining();
    if (remaining == null || remaining.isNegative() || remaining.isZero()) {
      throw new ModelTimeoutException("Plazo global económico agotado");
    }
  }

  private static PhysicalEvidence.Outcome outcome(RuntimeException failure) {
    var signal = GatewayFailureSignal.from(failure);
    if (signal.signal() == Signal.CANCELLED) {
      return PhysicalEvidence.Outcome.UNKNOWN;
    }
    return signal.signal() == Signal.ATTEMPT_TIMEOUT || signal.signal() == Signal.DEADLINE_EXHAUSTED
        || signal.failure().category() == ProviderFailureCategory.TIMEOUT
        ? PhysicalEvidence.Outcome.TIMEOUT : PhysicalEvidence.Outcome.FAILED;
  }

  private static long elapsed(long start) {
    return Math.max(0, (System.nanoTime() - start) / NANOS_PER_MILLI);
  }

  /** Sesión creada por begin, sin política de pagadores implícita. */
  public static final class Session {
    /** Comando original. */
    private final LogicalOperation originalCommand;
    /** Capacidad y estado durable. */
    private final EconomicLedgerPort.Reservation durableReservation;

    private Session(LogicalOperation commandParam, EconomicLedgerPort.Reservation reservationParam) {
      this.originalCommand = commandParam;
      this.durableReservation = reservationParam;
    }

    /** @return intención original */
    public LogicalOperation command() {
      return originalCommand;
    }

    /** @return estado y capacidad interna del claim */
    public EconomicLedgerPort.Reservation reservation() {
      return durableReservation;
    }
  }
}
