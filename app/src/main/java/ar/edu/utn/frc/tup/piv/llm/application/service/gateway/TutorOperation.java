package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import java.time.Duration;
import java.util.Objects;
import java.util.function.LongSupplier;

/** Plazo y contadores compartidos por todos los candidatos de una operación TUTOR. */
public final class TutorOperation {
  private static final long NANOS_PER_MILLI = 1_000_000L;
  private final LongSupplier ticker;
  private final long started;
  private final long totalNanos;
  private final int maxCandidates;
  private final int maxAttempts;
  private int candidates;
  private int attempts;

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
  public synchronized Duration remaining() {
    long elapsed = Math.max(0L, ticker.getAsLong() - started);
    return Duration.ofMillis(Math.max(0L, (totalNanos - elapsed) / NANOS_PER_MILLI));
  }

  /** @return si se pudo examinar otro candidato dentro del plazo y del límite */
  public synchronized boolean examineCandidate() {
    if (candidates >= maxCandidates || remaining().isZero()) {
      return false;
    }
    candidates++;
    return true;
  }

  /** Reserva un intento únicamente si aún cabe en la operación.
   * @param perAttemptTimeout tope del intento concreto
   * @return timeout efectivo, o cero si no se debe iniciar */
  public synchronized Duration startAttempt(Duration perAttemptTimeout) {
    Duration left = remaining();
    if (attempts >= maxAttempts || left.isZero()) {
      return Duration.ZERO;
    }
    attempts++;
    return left.compareTo(perAttemptTimeout) < 0 ? left : perAttemptTimeout;
  }

  /** @return cantidad de candidatos examinados */
  public synchronized int candidates() {
    return candidates;
  }

  /** @return cantidad de intentos Gateway despachados */
  public synchronized int attempts() {
    return attempts;
  }

  /** @return si resta capacidad temporal y de intentos */
  public synchronized boolean canAttempt() {
    return attempts < maxAttempts && !remaining().isZero();
  }

  /** @return si el backoff completo deja tiempo representable para otro intento */
  public synchronized boolean canWait(Duration backoff) {
    if (backoff == null || backoff.isNegative()) {
      return false;
    }
    return attempts < maxAttempts && remaining().compareTo(backoff.plusMillis(1)) >= 0;
  }
}
