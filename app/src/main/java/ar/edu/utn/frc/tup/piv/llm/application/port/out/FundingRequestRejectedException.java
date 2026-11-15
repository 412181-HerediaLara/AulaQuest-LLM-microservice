package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.Objects;

/** Funding request refused for a reason the teacher can act on.
 * Still a state conflict, so existing callers keep handling it. */
public class FundingRequestRejectedException extends IllegalStateException {
  /** Serializable by inheritance; no state beyond the reason. */
  private static final long serialVersionUID = 1L;
  /** Public reason. */
  private final Reason refusal;

  /** @param reasonParam public reason, never a credential detail */
  public FundingRequestRejectedException(Reason reasonParam) {
    super(Objects.requireNonNull(reasonParam, "reason").name());
    refusal = reasonParam;
  }

  /** @return public reason */
  public Reason reason() {
    return refusal;
  }

  /** Reasons the UI can explain; HTTP codes belong to the web adapter. */
  public enum Reason {
    /** The personal key is inactive, suspended or changed since it was chosen. */
    CREDENTIAL_UNAVAILABLE,
    /** The cohort or backing group has no explicit funding limit. */
    LIMITS_REQUIRED,
    /** The amount does not fit in the remaining limit. */
    LIMIT_EXHAUSTED
  }
}
