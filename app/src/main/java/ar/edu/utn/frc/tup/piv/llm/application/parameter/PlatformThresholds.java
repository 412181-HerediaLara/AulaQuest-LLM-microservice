package ar.edu.utn.frc.tup.piv.llm.application.parameter;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ParameterSourcePort;
import ar.edu.utn.frc.tup.piv.llm.domain.CalibrationMetrics.Thresholds;
import java.util.concurrent.atomic.AtomicReference;

/** Caches and reads the explicit platform PAR-14 value. */
final class PlatformThresholds {

  /** Backoffice source of the effective platform value. */
  private final ParameterSourcePort source;
  /** Latest platform event or HTTP result. */
  private final AtomicReference<Par14Thresholds.Versioned> value = new AtomicReference<>();
  /** Serializes the initial read. */
  private final Object lock = new Object();

  PlatformThresholds(ParameterSourcePort sourceParam) {
    source = sourceParam;
  }

  boolean update(Par14Thresholds.Versioned fresh) {
    var kept = value.accumulateAndGet(fresh, Par14Thresholds::newer);
    return fresh.equals(kept);
  }

  Thresholds current() {
    Par14Thresholds.Versioned published = value.get();
    if (published == null) {
      published = readIfMissing();
    }
    if (published == null) {
      throw unavailable("No hay un valor efectivo configurado para PAR-14.",
          new IllegalStateException("effective PAR-14 value is absent"));
    }
    return published.limits();
  }

  private Par14Thresholds.Versioned readIfMissing() {
    if (source == null) {
      return null;
    }
    synchronized (lock) {
      Par14Thresholds.Versioned published = value.get();
      if (published != null) {
        return published;
      }
      try {
        Thresholds read = source.read(null, Par14Thresholds.KEY)
            .map(Par14Thresholds::parse).orElse(null);
        if (read == null) {
          throw unavailable("Backoffice no tiene un valor efectivo configurado para PAR-14.",
              new IllegalStateException("effective PAR-14 value is absent or invalid"));
        }
        value.compareAndSet(null, new Par14Thresholds.Versioned(read, 0L));
        return value.get();
      } catch (RuntimeException failure) {
        throw unavailable("No se pudo leer la configuración PAR-14 de Backoffice.", failure);
      }
    }
  }

  private static CodedException unavailable(String detail, Throwable cause) {
    return CatalogCodes.unavailable(detail, "backoffice", cause);
  }
}
