package ar.edu.utn.frc.tup.piv.llm.it;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

/** Reloj UTC que el test mueve a mano: evita esperar tiempo real para cruzar la medianoche. */
final class MutableClock extends Clock {

  private volatile Instant now;

  MutableClock(Instant initial) {
    this.now = initial;
  }

  void set(Instant instant) {
    this.now = instant;
  }

  @Override
  public ZoneId getZone() {
    return ZoneOffset.UTC;
  }

  @Override
  public Clock withZone(ZoneId zone) {
    return this;
  }

  @Override
  public Instant instant() {
    return now;
  }
}
