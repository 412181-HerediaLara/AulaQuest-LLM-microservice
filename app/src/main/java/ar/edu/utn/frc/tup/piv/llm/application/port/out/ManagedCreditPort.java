package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.util.UUID;

/** Administrative activation of the existing credit ledger. */
public interface ManagedCreditPort {
  /** @param command verified activation terms
   * @return durable command identity */
  UUID activate(Activation command);

  /** @param scope verified tenant and cohort
   * @return current checkpoint readiness */
  Readiness readiness(CreditProvenancePort.Scope scope);

  record Readiness(String mode, long version, boolean reconciled, boolean backed, boolean drained) { }

  /** @param context verified tenant and actor
   * @param checkpoint original immutable checkpoint reference
   * @param frontend deployment and writer compatibility evidence
   * @param reason reason for the transition
   * @param version expected cohort version */
  record Activation(FundingRequestPort.Context context, String checkpoint, String frontend, String reason, long version) { }
}
