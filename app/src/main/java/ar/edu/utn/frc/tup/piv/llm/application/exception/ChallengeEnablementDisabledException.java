package ar.edu.utn.frc.tup.piv.llm.application.exception;

/**
 * Indicates that challenge enablement is intentionally unavailable until the
 * owning service publishes a supported integration contract.
 */
public final class ChallengeEnablementDisabledException extends CodedException {

  private static final long serialVersionUID = 1L;

  /** Creates the fail-closed challenge enablement error. */
  public ChallengeEnablementDisabledException() {
    super(
        CatalogCodes.SERVICE_UNAVAILABLE,
        "Challenge enablement is disabled because the owning service contract is not available");
  }
}
