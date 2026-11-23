package ar.edu.utn.frc.tup.piv.llm.domain.policy;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

// Cambio de modo programado: rige desde su fecha, sin esperar a un worker.
// Usa `//` y no Javadoc por el tope de líneas de PMD CommentSize.
//  - mode: modo al que pasa; nunca ORGANIZATION, que es inmediato.
//  - effectiveAt: desde cuándo rige.
//  - requestedBy y requestedAt: quién y cuándo lo pidió.
//  - fallback: respaldo que rige junto con el modo; null mantiene el vigente.
public record PendingModeChange(
    FunctionMode mode, Instant effectiveAt, UUID requestedBy, Instant requestedAt, PendingFallback fallback) {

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

  /** Cambio que mantiene el respaldo vigente.
   * @param modeParam modo al que pasa
   * @param effectiveAtParam desde cuándo rige
   * @param requestedByParam quién lo pidió
   * @param requestedAtParam cuándo se pidió */
  public PendingModeChange(FunctionMode modeParam, Instant effectiveAtParam, UUID requestedByParam,
      Instant requestedAtParam) {
    this(modeParam, effectiveAtParam, requestedByParam, requestedAtParam, null);
  }

  /** @param now instante de la consulta
   * @return si el cambio ya rige en {@code now}, la fecha incluida */
  public boolean isDue(Instant now) {
    return !effectiveAt.isAfter(now);
  }
}
