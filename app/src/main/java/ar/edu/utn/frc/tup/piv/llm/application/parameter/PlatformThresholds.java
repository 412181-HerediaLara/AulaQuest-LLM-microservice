package ar.edu.utn.frc.tup.piv.llm.application.parameter;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ParameterSourcePort;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Thresholds;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;

/** Caches and reads the explicit platform PAR-14 value. */
final class PlatformThresholds {

  /** Lifetime of an effective read. */
  private static final Duration TTL = Duration.ofMinutes(10);
  /** Delay before retrying a failed read. */
  private static final Duration RETRY = Duration.ofMinutes(1);
  /** Backoffice source of the effective platform value. */
  private final ParameterSourcePort source;
  /** Latest platform event or HTTP result. */
  private final AtomicReference<Par14Thresholds.Versioned> value = new AtomicReference<>();
  /** Cache clock. */
  private final Clock clock;
  /** End of the freshness window. */
  private volatile Instant freshUntil = Instant.EPOCH;
  /** Earliest retry after a failed refresh. */
  private volatile Instant retryAt = Instant.EPOCH;
  /** Serializes refreshes. */
  private final Object lock = new Object();

  PlatformThresholds(ParameterSourcePort sourceParam, Clock clockParam) {
    source = sourceParam;
    clock = clockParam;
  }

  boolean update(Par14Thresholds.Versioned fresh) {
    var kept = value.accumulateAndGet(fresh, Par14Thresholds::newer);
    boolean applied = fresh.equals(kept);
    if (applied) {
      freshUntil = clock.instant().plus(TTL);
    }
    return applied;
  }

  Thresholds current() {
    refreshIfStale();
    Par14Thresholds.Versioned published = value.get();
    if (published == null) {
      throw unavailable("No hay un valor efectivo configurado para PAR-14.",
          new IllegalStateException("effective PAR-14 value is absent"));
    }
    return published.limits();
  }

  private void refreshIfStale() {
    synchronized (lock) {
      Instant now = clock.instant();
      if (source == null || now.isBefore(freshUntil)) {
        return;
      }
      if (now.isBefore(retryAt)) {
        throw unavailable("No se pudo actualizar la configuraci?n PAR-14 de Backoffice.",
            new IllegalStateException("effective PAR-14 value is stale"));
      }
      Par14Thresholds.Versioned before = value.get();
      try {
        Thresholds read = source.read(null, Par14Thresholds.KEY)
            .map(Par14Thresholds::parse).orElse(null);
        if (read == null) {
          throw unavailable("Backoffice no tiene un valor efectivo configurado para PAR-14.",
              new IllegalStateException("effective PAR-14 value is absent or invalid"));
        }
        value.compareAndSet(before,
            new Par14Thresholds.Versioned(read, before == null ? 0L : before.version()));
        freshUntil = now.plus(TTL);
      } catch (CodedException failure) {
        retryAt = now.plus(RETRY);
        throw failure;
      } catch (RuntimeException failure) {
        retryAt = now.plus(RETRY);
        throw unavailable("No se pudo leer la configuraci?n PAR-14 de Backoffice.", failure);
      }
    }
  }

  private static CodedException unavailable(String detail, Throwable cause) {
    return CatalogCodes.unavailable(detail, "backoffice", cause);
  }
}
