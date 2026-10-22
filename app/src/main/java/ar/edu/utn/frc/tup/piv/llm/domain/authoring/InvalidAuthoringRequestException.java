package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

import java.util.List;

/** The HTTP ChangeSet request does not satisfy the contract. */
public final class InvalidAuthoringRequestException extends RuntimeException {
  private static final long serialVersionUID = 1L;

  /** Readable reasons without echoing untrusted content. */
  private final List<String> violations;

  /** @param violationsParam rejection reasons */
  public InvalidAuthoringRequestException(List<String> violationsParam) {
    super("The ChangeSet request is invalid");
    this.violations = List.copyOf(violationsParam);
  }

  /** @return rejection reasons */
  public List<String> violations() {
    return violations;
  }
}
