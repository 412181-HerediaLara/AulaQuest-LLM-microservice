package ar.edu.utn.frc.tup.piv.llm.domain.authoring;

/** Durable state of a ChangeSet request. */
public enum AuthoringStatus {
  /** Accepted and waiting for a queue turn. */
  PENDING,
  /** Claimed by a worker; the lease prevents two concurrent executions. */
  GENERATING,
  /** ChangeSet validated and available to Practical. */
  READY,
  /** Failed safely; the reason is stored in {@code failureCode}. */
  FAILED,
  /** Expired without being consumed. */
  EXPIRED
}
