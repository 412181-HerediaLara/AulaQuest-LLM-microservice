package ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.EconomicLedgerPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.LogicalOperation;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/** Capacidad compartida por candidatos y workers, sin contenido del proveedor. */
public final class GatewayLogicalSession {
  /** Ledger único. */
  private final EconomicLedgerPort ledger;
  /** Reserva y comando originales. */
  private final GatewayEconomicExecutor.Session session;
  /** Diagnóstico acotado. */
  private final EconomicTelemetry telemetry;
  /** Inicio monotónico de la sesión. */
  private final long started = System.nanoTime();
  /** Plazo total, incluyendo los intentos fallidos. */
  private final Duration timeout;
  /** Una autorización sin acknowledgement también puede haber hecho commit. */
  private boolean exposed;
  /** Cierre del llamador; impide un envío o confirmación tardíos. */
  private boolean closed;
  /** Identidad validada por el Gateway, nunca elegida desde el proveedor. */
  private UUID winner;

  GatewayLogicalSession(EconomicLedgerPort ledgerParam, GatewayEconomicExecutor.Session sessionParam,
      EconomicTelemetry telemetryParam, Duration timeoutParam) {
    ledger = ledgerParam;
    session = sessionParam;
    telemetry = telemetryParam;
    timeout = timeoutParam;
    if (session.reservation().claim() == null) {
      throw new EconomicFailure(EconomicFailure.Reason.ATTEMPT_IN_FLIGHT);
    }
  }

  /** @return identidad durable de la operación */
  public UUID id() {
    return session.reservation().operationId();
  }

  /** @return términos inmutables para impedir mezcla de funciones */
  public LogicalOperation command() {
    return session.command();
  }

  /** @param attempt destino ya resuelto y validado
   * @return permiso nuevo; false nunca autoriza red */
  public synchronized boolean authorize(EconomicLedgerPort.Attempt attempt) {
    requireLive();
    exposed = true;
    try {
      return ledger.authorize(session.reservation().claim(), attempt);
    } catch (EconomicFailure failure) {
      telemetry.rejection(EconomicTelemetry.Command.AUTHORIZE, failure.reason());
      throw failure;
    }
  }

  /** @param attempt intento cuya respuesta pasó la validación técnica */
  public synchronized void valid(UUID attempt) {
    if (!closed) {
      winner = attempt;
    }
  }

  synchronized void confirm() {
    requireLive();
    if (winner == null) {
      throw new EconomicFailure(EconomicFailure.Reason.INVALID_EVIDENCE);
    }
    // El commit puede completarse sin acknowledgement: nunca volver a
    // despachar.
    closed = true;
    try {
      ledger.confirm(session.reservation().claim(), winner);
    } catch (EconomicFailure failure) {
      telemetry.rejection(EconomicTelemetry.Command.CONFIRM, failure.reason());
      throw failure;
    }
  }

  synchronized void abort(RuntimeException original) {
    closed = true;
    if (!exposed) {
      try {
        ledger.release(session.reservation().claim());
      } catch (RuntimeException releaseFailure) {
        original.addSuppressed(releaseFailure);
      }
    }
  }

  private void requireLive() {
    // Chequeo local conservador: requiere relojes sincronizados con PostgreSQL.
    // El ledger vuelve a validar lease/fencing con su reloj de DB, autoridad
    // final.
    Instant expires = session.reservation().expiresAt();
    if (closed || expires == null || !expires.isAfter(Instant.now())
        || Duration.ofNanos(Math.max(0, System.nanoTime() - started)).compareTo(timeout) >= 0) {
      throw new EconomicFailure(EconomicFailure.Reason.STALE_CLAIM);
    }
  }
}
