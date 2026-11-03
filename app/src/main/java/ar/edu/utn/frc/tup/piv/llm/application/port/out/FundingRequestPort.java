package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.consumption.FundsAmount;
import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;

/** Persistence of authorized pending requests; requesting never creates capacity. */
public interface FundingRequestPort {
  /** @param change approved limit configuration
   * @return durable policy identity */
  UUID configureLimit(LimitChange change);

  /** @param request authorized request with verified credential revision
   * @return pending source identity, stable on replay */
  UUID request(Request request);

  /** @param context authorized owner
   * @param credential owned credential identity, without public revision or group
   * @param amountUsd exact internal budget requested
   * @return durable pending source */
  UUID requestOwned(Context context, UUID credential, BigDecimal amountUsd);

  /** @param cancellation authorized owner cancellation
   * @return cancelled source identity */
  UUID cancel(Cancellation cancellation);

  /** @param checkpoint organization, cohort, evidence and trace
   * @param actor real human author, never a service impersonation
   * @param key operation identity */
  record Context(CreditProvenancePort.Checkpoint checkpoint, UUID actor, UUID key) {
    /** Requires explicit human actor and idempotency key. */
    public Context {
      Objects.requireNonNull(checkpoint, "checkpoint");
      Objects.requireNonNull(actor, "actor");
      Objects.requireNonNull(key, "key");
    }
  }

  /** @param context authorized command
   * @param kind COHORT or independently verified BACKING_GROUP
   * @param subjectId cohort or verified economic group
   * @param amountUsd exact configured limit
   * @param expectedVersion zero for creation */
  record LimitChange(Context context, String kind, UUID subjectId, BigDecimal amountUsd, long expectedVersion) {
    /** Validates precision without PostgreSQL rounding. */
    public LimitChange {
      Objects.requireNonNull(context, "context");
      Objects.requireNonNull(subjectId, "subjectId");
      if (!"COHORT".equals(kind) && !"BACKING_GROUP".equals(kind) || expectedVersion < 0) {
        throw new IllegalArgumentException("Invalid funding limit");
      }
      amountUsd = FundsAmount.parse(Objects.requireNonNull(amountUsd, "amountUsd").toPlainString());
    }
  }

  /** @param context authorized owner command
   * @param credentialId owned personal credential
   * @param credentialRevision stable configuration revision, internal only
   * @param backingGroup verified group or null when unknown
   * @param amountUsd exact positive request */
  record Request(Context context, UUID credentialId, String credentialRevision, UUID backingGroup, BigDecimal amountUsd) {
    /** Rejects unknown precision and missing revision. */
    public Request {
      Objects.requireNonNull(context, "context");
      Objects.requireNonNull(credentialId, "credentialId");
      amountUsd = FundsAmount.parse(Objects.requireNonNull(amountUsd, "amountUsd").toPlainString());
      if (amountUsd.signum() == 0 || credentialRevision == null || !credentialRevision.matches("[a-f0-9]{64}")) {
        throw new IllegalArgumentException("Invalid funding request");
      }
    }
  }

  /** @param context authorized owner command
   * @param sourceId pending source */
  record Cancellation(Context context, UUID sourceId) {
    /** Requires explicit source and context. */
    public Cancellation {
      Objects.requireNonNull(context, "context");
      Objects.requireNonNull(sourceId, "sourceId");
    }
  }
}
