package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.consumption.FundsAmount;
import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;

/** Financial command boundary. */
public interface FundingBackingPort {
  /** @param change approved restriction or reactivation
   * @return durable command identity */
  UUID change(Change change);

  /** @param substitution approved institutional replacement
   * @return durable command identity */
  UUID substitute(Substitution substitution);

  /** @param context economic approver
   * @param source teacher source
   * @param state ACTIVE, FROZEN or REVIEW_REQUIRED
   * @param credential replacement personal credential for ACTIVE, otherwise null
   * @param sourceVersion expected source version
   * @param cohortVersion expected cohort version */
  record Change(FundingRequestPort.Context context, UUID source, String state, UUID credential,
      long sourceVersion, long cohortVersion) {
    /** Requires explicit identities and versions. */
    public Change {
      Objects.requireNonNull(context, "context");
      Objects.requireNonNull(source, "source");
      if (!java.util.List.of("ACTIVE", "FROZEN", "REVIEW_REQUIRED").contains(state)
          || "ACTIVE".equals(state) && credential == null || sourceVersion <= 0 || cohortVersion <= 0) {
        throw new IllegalArgumentException("Invalid source regularization");
      }
      if (!"ACTIVE".equals(state) && credential != null) {
        throw new IllegalArgumentException("A restriction cannot replace its backing credential");
      }
    }
  }

  /** @param context economic approver
   * @param source restricted teacher source
   * @param amountUsd exact institutional replacement, without another student credit
   * @param sourceVersion expected source version
   * @param cohortVersion expected cohort version */
  record Substitution(FundingRequestPort.Context context, UUID source, BigDecimal amountUsd, long sourceVersion, long cohortVersion) {
    /** Administrative precision remains four USD decimals. */
    public Substitution {
      Objects.requireNonNull(context, "context");
      Objects.requireNonNull(source, "source");
      amountUsd = FundsAmount.parse(Objects.requireNonNull(amountUsd, "amountUsd").toPlainString());
      if (amountUsd.signum() <= 0 || sourceVersion <= 0 || cohortVersion <= 0) {
        throw new IllegalArgumentException("Invalid backing substitution");
      }
    }
  }
}
