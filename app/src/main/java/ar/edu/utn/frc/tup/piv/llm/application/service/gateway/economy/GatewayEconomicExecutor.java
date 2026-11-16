package ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.EconomicLedgerPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PhysicalAttemptPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.LogicalOperation;
import java.time.Duration;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Frontera interna sin conexión a funcionalidades externas. */
@Component
public final class GatewayEconomicExecutor {
  /** Máximo de lease soportado por el ledger existente. */
  private static final Duration MAX_LEASE = Duration.ofMinutes(5);
  /** Margen para persistir el cierre, sin extender operaciones expuestas. */
  private static final Duration CLOSING_MARGIN = Duration.ofSeconds(5);
  /** Ledger lógico interno. */
  private final EconomicLedgerPort ledger;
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
   * @param timeout (0,295] s (+5 s de lease); inválido: MISSING_CONFIGURATION
   * @param body selector y candidatos existentes
   * @return resultado confirmado una sola vez */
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
