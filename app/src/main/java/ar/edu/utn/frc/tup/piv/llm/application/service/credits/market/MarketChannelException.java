package ar.edu.utn.frc.tup.piv.llm.application.service.credits.market;

import java.util.Objects;

/** Stable, non-sensitive B8 rejection; the code is the contract. */
public class MarketChannelException extends RuntimeException {
  /** Serializable by inheritance; no state beyond the code. */
  private static final long serialVersionUID = 1L;
  /** Contract code. */
  private final Code reason;

  /** @param codeParam stable contract code */
  public MarketChannelException(Code codeParam) {
    this(codeParam, null);
  }

  /** @param codeParam stable contract code
   * @param cause internal failure kept for logs only */
  public MarketChannelException(Code codeParam, Throwable cause) {
    super(Objects.requireNonNull(codeParam, "code").name(), cause);
    reason = codeParam;
  }

  /** @return stable contract code */
  public Code code() {
    return reason;
  }

  /** Candidate v1 catalogue; HTTP statuses belong to the web adapter. */
  public enum Code {
    /** Caller is not an approved technical identity for the operation. */
    CALLER_NOT_AUTHORIZED(false),
    /** Declared organization differs from the signed one. */
    CONTEXT_MISMATCH(false),
    /** Cohort unknown, not managed or outside the organization. */
    CONTEXT_NOT_FOUND(false),
    /** No pool provisioned by an authorized G03 actor for the offer. */
    CAPACITY_POOL_NOT_FOUND(false),
    /** Pool exists but no longer accepts new reservations. */
    CAPACITY_POOL_CLOSED(false),
    /** Historical pool has no G03-authorized package definition. */
    PACKAGE_NOT_CONFIGURED(false),
    /** Exactly one authorized package is required. */
    PACKAGE_MISMATCH(false),
    /** No order with this reference for this caller and tenant. */
    ORDER_NOT_FOUND(false),
    /** Same order identity with different immutable terms. */
    IDEMPOTENCY_CONFLICT(false),
    /** Order exists but its durable state forbids the action. */
    ORDER_STATE_CONFLICT(false),
    /** Order already delivered: no ordinary cancellation. */
    ALREADY_DELIVERED(false),
    /** A paid order was closed or its rights were withdrawn. */
    ORDER_CLOSED(false),
    /** A closure cannot undo a successful delivery. */
    ORDER_ALREADY_DELIVERED(false),
    /** The full delivered package is not eligible for withdrawal. */
    ORDER_NOT_WITHDRAWABLE(false),
    /** Backing frozen or under review: waits for G03 reconciliation. */
    DELIVERY_BLOCKED(true),
    /** Coins retained, not debited: not deliverable or cancellable yet. */
    PAYMENT_HELD(true),
    /** Hold ended without debit: never deliverable. */
    PAYMENT_RELEASED(false),
    /** Debit committed: cancellation would contradict it. */
    PAYMENT_COMMITTED(false),
    /** Authority answer does not bind tenant, buyer, order and hold. */
    PAYMENT_EVIDENCE_MISMATCH(false),
    /** No authoritative monetary answer; outcome stays unknown. */
    PAYMENT_UNVERIFIABLE(true),
    /** Invalid request shape or quantity. */
    INVALID_REQUEST(false),
    /** Replenishment: the pool configuration changed since the caller read it. */
    CAPACITY_POOL_VERSION_CONFLICT(false),
    /** Replenishment: the pool belongs to another offer of the same cohort. */
    OFFER_MISMATCH(false),
    /** Replenishment: the cohort lacks usable free capacity; funding may fix it. */
    INSUFFICIENT_COHORT_CAPACITY(true),
    /** Replenishment: only frozen or under-review capacity would cover it. */
    COHORT_CAPACITY_RESTRICTED(true),
    /** Replenishment relayed by Mercado: the declared teacher lacks authority. */
    REQUESTER_NOT_AUTHORIZED(false),
    /** Identity or Courses did not answer for the teacher; nothing written. */
    REQUESTER_UNVERIFIABLE(true);

    /** Whether an identical retry may later succeed. */
    private final boolean retry;

    Code(boolean retryParam) {
      retry = retryParam;
    }

    /** @return whether an identical retry may later succeed */
    public boolean retryable() {
      return retry;
    }
  }
}
