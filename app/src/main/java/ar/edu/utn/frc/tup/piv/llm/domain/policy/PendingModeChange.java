package ar.edu.utn.frc.tup.piv.llm.domain.policy;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Cambio de modo programado: rige desde su fecha, sin esperar a un worker.
 * @param mode modo al que pasa; nunca ORGANIZATION, que es inmediato
 * @param effectiveAt desde cuándo rige
 * @param requestedBy quién lo pidió
 * @param requestedAt cuándo se pidió */
public record PendingModeChange(
    FunctionMode mode, Instant effectiveAt, UUID requestedBy, Instant requestedAt) {

  /** Valida que el cambio esté completo y sea de los que se programan. */
  public PendingModeChange {
    Objects.requireNonNull(mode, "mode");
    Objects.requireNonNull(effectiveAt, "effectiveAt");
    Objects.requireNonNull(requestedBy, "requestedBy");
    Objects.requireNonNull(requestedAt, "requestedAt");
    if (mode.takesEffectImmediately()) {
      throw new IllegalArgumentException(
          "El cambio a " + mode + " es inmediato: no se programa");
    }
  }

  /** @param now instante de la consulta
   * @return si el cambio ya rige en {@code now}, la fecha incluida */
  public boolean isDue(Instant now) {
    return !effectiveAt.isAfter(now);
  }
}
