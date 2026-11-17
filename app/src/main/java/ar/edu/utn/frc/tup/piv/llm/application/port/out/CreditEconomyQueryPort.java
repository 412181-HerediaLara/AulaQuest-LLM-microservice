package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Consistent read-only projections, all amounts exact CREDITS_V1 strings. */
public interface CreditEconomyQueryPort {
  /** @param scope authorized tenant and cohort
   * @return financial position, without source credentials */
  Course course(CreditProvenancePort.Scope scope);

  /** @param scope authorized tenant and cohort
   * @param student authorized beneficiary
   * @return real obligations and pending acquired rights */
  Student student(CreditProvenancePort.Scope scope, UUID student);

  /** @param scope authorized tenant and cohort with origin permission
   * @return non-secret source administration */
  List<Source> sources(CreditProvenancePort.Scope scope);

  /** @param scope authorized economic policy context
   * @return current configured limits and quota utilization */
  List<Policy> limits(CreditProvenancePort.Scope scope);

  /** @param scope authorized tenant and cohort
   * @param student null for authorized cohort history, otherwise own student
   * @return last one hundred public movements; never private command payloads */
  List<Movement> history(CreditProvenancePort.Scope scope, UUID student);

  /** @param cohort cohort
   * @param mode transition mode
   * @param version financial version
   * @param policy conversion policy
   * @param finances financial capacity */
  record Course(UUID cohort, String mode, long version, String policy, CourseFinances finances) { }


  record CourseFinances(String total, String institutional, String teacher, String assigned, String market,
      String frozen, String distributable) { }


  // mode: TRACKING or MANAGED, from the same snapshot as the position.
  record Student(UUID cohort, UUID student, String mode, String policy, Balance balance, Acquired acquired,
      Restrictions restrictions, Reduction reduction, List<SourceBalance> breakdown, List<Purchase> purchases) { }

  record SourceBalance(String funding, String acquisition, String backing, String reason, Instant restrictedAt,
      String assigned, String consumed, String reserved, String usable, String frozen) { }

  record Purchase(String order, String delivered, String withdrawn, String remaining, boolean eligible, String disposition) { }

  /** @param assigned absolute assignment
   * @param consumed canonical consumption
   * @param reserved canonical reservations
   * @param available historical accounting available
   * @param usable valid capacity after restrictions and real obligations */
  record Balance(String assigned, String consumed, String reserved, String available, String usable) { }

  /** @param gross original acquired allocation
   * @param priorConsumption still applied to consumption predating acquisition
   * @param reserved acquired rights held for outstanding operations
   * @param free purchased pending rights outside reservations
   * @param protectedTotal purchased pending rights, including reservations */
  record Acquired(String gross, String priorConsumption, String reserved, String free, String protectedTotal) { }

  /** @param frozen assigned pending capacity restricted by backing
   * @param purchasedFrozen acquired pending restricted rights
   * @param reason public restriction code, nullable
   * @param frozenUnreserved restricted rights outside reservations */
  record Restrictions(String frozen, String purchasedFrozen, String reason, String frozenUnreserved) { }

  /** @param minimumAbsolute absolute financial floor
   * @param maximum current materializable discretionary reduction */
  record Reduction(String minimumAbsolute, String maximum) { }


  record Source(UUID id, String kind, UUID responsible, String requested, String funded, String approval,
      String backing, String reason, long version) { }

  record Policy(UUID id, String kind, UUID subject, String limit, String used, String remaining, long version) { }

  /** @param id immutable posting
   * @param operation public operation kind
   * @param dimension accounting dimension
   * @param amount signed exact credits
   * @param occurredAt durable timestamp
   * @param domain AI domain of the referenced ledger fact, or null */
  record Movement(UUID id, String operation, String dimension, String amount, Instant occurredAt, String domain) { }
}
