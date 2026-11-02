package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.Objects;
import java.util.UUID;

/** Accounting authority boundary (B8, PROPUESTO). Only this port can
 * establish COMMITTED; LLM never infers a debit from a caller's claim.
 * No production adapter exists until a verifiable proof is agreed. */
public interface MonetaryDebitVerificationPort {
  /** Opaque Accounting reference bound. */
  int MAX_HOLD = 120;

  /** @param claim terms bound to the order, plus the declared hold
   * @return the authority's statement; UNVERIFIABLE when unavailable */
  Verification verify(Claim claim);

  /** Monetary state asserted by the authority, never by the caller. */
  enum Status {
    /** Debit confirmed: the only state that allows delivery. */
    COMMITTED,
    /** Coins retained but not debited: may still become COMMITTED. */
    HELD,
    /** Terminal without debit: released, rejected, expired, never made. */
    RELEASED,
    /** No authoritative answer: neither success nor failure. */
    UNVERIFIABLE
  }

  /** @param organization tenant bound to the LLM order
   * @param student buyer bound to the LLM order
   * @param order commercial order reference bound to the LLM order
   * @param offer offer of the pool the LLM order reserved from
   * @param credits whole credits the LLM order reserved
   * @param hold declared hold, or null to resolve it by order */
  record Claim(UUID organization, UUID student, String order, String offer, long credits, String hold) {
    /** Requires the bound identity and terms; the hold stays opaque. */
    public Claim {
      Objects.requireNonNull(organization, "organization");
      Objects.requireNonNull(student, "student");
      Objects.requireNonNull(order, "order");
      Objects.requireNonNull(offer, "offer");
      if (credits <= 0 || hold != null && (hold.isBlank() || hold.length() > MAX_HOLD)) {
        throw new IllegalArgumentException("Invalid monetary claim");
      }
    }
  }

  // The authority's statement: status, the tenant it attributes the hold
  // to, the account it debited or retained, the order it correlated, the
  // offer and credit quantity it charged for, and its hold identity.
  record Verification(Status status, UUID organization, UUID student, String order, String offer, long credits,
      String hold) {
    /** Requires a status; identities may be absent when unverifiable. */
    public Verification {
      Objects.requireNonNull(status, "status");
    }

    /** @return a statement with no authoritative content */
    public static Verification unverifiable() {
      return new Verification(Status.UNVERIFIABLE, null, null, null, null, 0, null);
    }

    /** @param claim bound terms
     * @return true only when every authority identity and term matches */
    public boolean binds(Claim claim) {
      return claim.organization().equals(organization) && claim.student().equals(student)
          && claim.order().equals(order) && claim.offer().equals(offer) && claim.credits() == credits
          && hold != null && (claim.hold() == null || claim.hold().equals(hold));
    }
  }
}
