package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.OperationDeadline;
import java.time.Duration;
import java.util.Objects;
import java.util.function.LongSupplier;

/** Plazo y contadores compartidos por todos los candidatos de una operación TUTOR. */
public final class TutorOperation implements OperationDeadline {
  /** Conversión de nanos a milisegundos. */
  private static final long NANOS_PER_MILLI = 1_000_000L;
  /** Fuente monotónica de tiempo. */
  private final LongSupplier ticker;
  /** Inicio de la operación. */
  private final long started;
  /** Presupuesto temporal total en nanos. */
  private final long totalNanos;
  /** Candidatos examinables. */
  private final int maxCandidates;
  /** Intentos despachables. */
  private final int maxAttempts;
  /** Candidatos ya examinados. */
  private int examinedCount;
  /** Intentos ya despachados. */
  private int attemptCount;
  /** La inferencia real de un permiso HALF_OPEN respondió correctamente. */
  private boolean recoveryObserved;

  /** @param total plazo de la operación completa
   * @param candidateLimit candidatos que se pueden examinar
   * @param attemptLimit callbacks Gateway que se pueden despachar
   * @param tickerParam reloj monotónico inyectable */
  public TutorOperation(Duration total, int candidateLimit, int attemptLimit, LongSupplier tickerParam) {
    if (total == null || total.isNegative() || total.isZero()
        || total.toMillis() < 1 || candidateLimit < 1 || attemptLimit < 1) {
      throw new IllegalArgumentException("Los límites de TUTOR deben ser positivos y representables");
    }
    ticker = Objects.requireNonNull(tickerParam, "ticker");
    started = ticker.getAsLong();
    totalNanos = total.toNanos();
    maxCandidates = candidateLimit;
    maxAttempts = attemptLimit;
  }

  /** @return milisegundos completos todavía disponibles, nunca negativos */
  @Override
  public synchronized Duration remaining() {
    long elapsed = Math.max(0L, ticker.getAsLong() - started);
    return Duration.ofMillis(Math.max(0L, (totalNanos - elapsed) / NANOS_PER_MILLI));
  }

  /** @return si se pudo examinar otro candidato dentro del plazo y del límite */
  public synchronized boolean examineCandidate() {
    if (examinedCount >= maxCandidates || remaining().isZero()) {
      return false;
    }
    examinedCount++;
    return true;
  }

  /** Reserva un intento únicamente si aún cabe en la operación.
   * @param perAttemptTimeout tope del intento concreto
   * @return timeout efectivo, o cero si no se debe iniciar */
  public synchronized Duration startAttempt(Duration perAttemptTimeout) {
    Duration left = remaining();
    if (attemptCount >= maxAttempts || left.isZero()) {
      return Duration.ZERO;
    }
    attemptCount++;
    return left.compareTo(perAttemptTimeout) < 0 ? left : perAttemptTimeout;
  }

  /** @return cantidad de candidatos examinados */
  public synchronized int candidates() {
    return examinedCount;
  }

  /** @return cantidad de intentos Gateway despachados */
  public synchronized int attempts() {
    return attemptCount;
  }

  /** Marca éxito confirmado del probe real de recovery. */
  public synchronized void markRecoverySucceeded() {
    recoveryObserved = true;
  }

  /** @return si un permiso HALF_OPEN produjo una respuesta válida */
  public synchronized boolean recoverySucceeded() {
    return recoveryObserved;
  }

  /** @return si resta capacidad temporal y de intentos */
  public synchronized boolean canAttempt() {
    return attemptCount < maxAttempts && !remaining().isZero();
  }

  /** @param backoff espera antes de otro intento
   * @return si el backoff completo deja tiempo representable para otro intento */
  public synchronized boolean canWait(Duration backoff) {
    if (backoff == null || backoff.isNegative()) {
      return false;
    }
    return attemptCount < maxAttempts && remaining().compareTo(backoff.plusMillis(1)) >= 0;
  }
}
