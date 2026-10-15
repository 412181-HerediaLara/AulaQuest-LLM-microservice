package ar.edu.utn.frc.tup.piv.llm.domain;

import java.util.Objects;

/** Snapshot de disponibilidad del evaluador junto al código seguro de su causa.
 * @param state estado observable del evaluador
 * @param reasonCode código seguro que describe el motivo del snapshot */
public record EvaluatorAvailability(State state, String reasonCode) {

  /** Valida el estado y el motivo persistible.
   * @param state estado observable
   * @param reasonCode código seguro de motivo */
  public EvaluatorAvailability {
    Objects.requireNonNull(state, "state is required");
    if (reasonCode == null || reasonCode.isBlank()) {
      throw new IllegalArgumentException("reasonCode is required");
    }
  }

  /** Estado binario de disponibilidad del evaluador. */
  public enum State {
    /** El deployment evaluador está disponible. */
    AVAILABLE,
    /** El deployment evaluador no está disponible. */
    UNAVAILABLE
  }
}
