package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.Objects;
import java.util.UUID;

/** Economic approval is separate from technical credential ownership. */
public interface FundingApprovalPort {
  /** @param decision authorized decision about an existing pending contribution
   * @return stable command identity */
  UUID decide(Decision decision);

  /** @param context economic approver and evidence
   * @param sourceId pending contribution
   * @param approve true to approve exact requested amount
   * @param sourceVersion optimistic source version
   * @param cohortVersion optimistic economy version */
  record Decision(FundingRequestPort.Context context, UUID sourceId, boolean approve, long sourceVersion, long cohortVersion) {
    /** Requires complete identity and optimistic versions. */
    public Decision {
      Objects.requireNonNull(context, "context");
      Objects.requireNonNull(sourceId, "sourceId");
      if (sourceVersion <= 0 || cohortVersion <= 0) {
        throw new IllegalArgumentException("Positive source and economy versions are required");
      }
    }
  }
}
