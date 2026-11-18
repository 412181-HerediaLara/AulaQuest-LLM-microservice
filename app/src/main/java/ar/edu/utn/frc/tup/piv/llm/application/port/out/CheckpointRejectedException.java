package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.Objects;

/** Checkpoint refused by a known precondition, before persistence raises an
 * integrity error. Still a state conflict for existing callers. */
public class CheckpointRejectedException extends IllegalStateException {
  /** Serializable by inheritance; no state beyond the reason. */
  private static final long serialVersionUID = 1L;
  /** Public reason. */
  private final Reason refusal;

  /** @param reasonParam public reason */
  public CheckpointRejectedException(Reason reasonParam) {
    super(Objects.requireNonNull(reasonParam, "reason").name());
    refusal = reasonParam;
  }

  /** @return public reason */
  public Reason reason() {
    return refusal;
  }

  /** Reasons the UI can explain; HTTP codes belong to the web adapter. */
  public enum Reason {
    /** The cohort already has a checkpoint with another reference. */
    REFERENCE_CONFLICT,
    /** This service has no projection of the cohort's organization yet. */
    ORGANIZATION_UNVERIFIED
  }
}
