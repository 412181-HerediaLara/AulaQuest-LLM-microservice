package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.OperationDeadline;
import java.time.Duration;
import java.util.Objects;
import java.util.function.LongSupplier;

/** Plazo y contadores compartidos por todos los candidatos de una operación TUTOR. */
public final class TutorOperation implements OperationDeadline {
  /** Conversión de nanos a milisegundos. */
  private static final long NANOS_PER_MILLI = 1_000_000L;
  /** Lo mínimo que tiene que quedarle al intento en curso para guardar la reserva:
   * un modelo rápido tarda ~1 s, y partir menos tiempo hace cortar a los dos. */
  private static final long MIN_ATTEMPT_NANOS = 1200 * NANOS_PER_MILLI;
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
  /** Tiempo que un intento deja libre cuando todavía queda otro candidato. */
  private final long reserveNanos;
  /** Si después del candidato en curso queda otro que puede responder. */
  private boolean anotherCandidate;
  /** Si el tope del último intento lo puso la reserva y no el plazo. */
  private boolean cutByReserve;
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
    this(total, candidateLimit, attemptLimit, Duration.ZERO, tickerParam);
  }

  /** @param total plazo de la operación completa
   * @param candidateLimit candidatos que se pueden examinar
   * @param attemptLimit callbacks Gateway que se pueden despachar
   * @param reserve tiempo que se le guarda al candidato siguiente
   * @param tickerParam reloj monotónico inyectable */
  public TutorOperation(
      Duration total, int candidateLimit, int attemptLimit, Duration reserve, LongSupplier tickerParam) {
    if (reserve == null || reserve.isNegative()) {
      throw new IllegalArgumentException("La reserva de TUTOR no puede ser negativa");
    }
    if (total == null || total.isNegative() || total.isZero()
        || total.toMillis() < 1 || candidateLimit < 1 || attemptLimit < 1) {
      throw new IllegalArgumentException("Los límites de TUTOR deben ser positivos y representables");
    }
    ticker = Objects.requireNonNull(tickerParam, "ticker");
    started = ticker.getAsLong();
    totalNanos = total.toNanos();
    maxCandidates = candidateLimit;
    maxAttempts = attemptLimit;
    reserveNanos = reserve.toNanos();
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

  /** Avisa si al candidato que va a intentar le sigue otro: en ese caso su
   * intento deja libre la reserva, para que un modelo lento no se lleve el
   * plazo entero y el siguiente todavía llegue a responder.
   * @param another si queda otro candidato después del actual */
  public synchronized void followedByAnother(boolean another) {
    anotherCandidate = another;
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
    Duration usable = left;
    // Sin margen para los dos, el intento en curso usa lo que queda.
    if (anotherCandidate && left.toNanos() - reserveNanos >= MIN_ATTEMPT_NANOS) {
      usable = left.minusNanos(reserveNanos);
    }
    cutByReserve = usable.compareTo(left) < 0 && usable.compareTo(perAttemptTimeout) < 0;
    return usable.compareTo(perAttemptTimeout) < 0 ? usable : perAttemptTimeout;
  }

  /** Un timeout así lo provocó el reparto del plazo, no el proveedor: no
   * cuenta como falla para su breaker.
   * @return si el tope del último intento lo puso la reserva del siguiente */
  public synchronized boolean attemptCutByReserve() {
    return cutByReserve;
  }

  /** @return candidatos que todavía se pueden examinar */
  public synchronized int candidatesLeft() {
    return maxCandidates - examinedCount;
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
