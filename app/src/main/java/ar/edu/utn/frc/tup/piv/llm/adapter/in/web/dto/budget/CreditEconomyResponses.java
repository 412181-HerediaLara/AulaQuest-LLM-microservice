package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.budget;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CreditEconomyQueryPort;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Explicit public projections; application records never travel on the HTTP wire. */
public final class CreditEconomyResponses {
  private CreditEconomyResponses() { }

  /** Cohort financial position, without credentials or activation commands.
   * @param cohort verified cohort
   * @param mode tracking or managed state
   * @param version optimistic financial version
   * @param policy credits conversion identifier
   * @param finances exact financial capacity */
  public record Course(@JsonProperty("course_cohort_id") UUID cohort, String mode, long version,
      @JsonProperty("policy_version") String policy, CourseFinances finances) { }

  /** @param value consistent application snapshot
   * @return public cohort projection */
  public static Course course(CreditEconomyQueryPort.Course value) {
    return new Course(value.cohort(), value.mode(), value.version(), value.policy(), CourseFinances.from(value.finances()));
  }

  /** Exact CREDITS_V1 capacities; market commitment is part of the single pool.
   * @param contributions financing components
   * @param commitments capacity location and restrictions */
  public record CourseFinances(@JsonUnwrapped Contributions contributions, @JsonUnwrapped Commitments commitments) {
    private static CourseFinances from(CreditEconomyQueryPort.CourseFinances value) {
      return new CourseFinances(new Contributions(value.total(), value.institutional(), value.teacher()),
          new Commitments(value.assigned(), value.market(), value.frozen(), value.distributable()));
    }
  }

  /** @param total aggregate authorized financing
   * @param institutional institutional contribution
   * @param teacher teacher contributions */
  public record Contributions(String total, String institutional, String teacher) { }

  /** @param assigned student assignments
   * @param market market commitments
   * @param frozen restricted capacity
   * @param distributable usable uncommitted course capacity */
  public record Commitments(String assigned, String market, String frozen, String distributable) { }

  /** Student obligations, remaining rights and safe discretionary reduction.
   * @param identity authorized beneficiary and cohort
   * @param balance canonical and usable balances
   * @param acquired acquired allocation and rights
   * @param restrictions public restrictions
   * @param reduction materializable reduction limits
   * @param breakdown amounts by source and acquisition categories
   * @param purchases commercial rights belonging to the student */
  public record Student(@JsonUnwrapped StudentIdentity identity, Balance balance, Acquired acquired,
      Restrictions restrictions, Reduction reduction, List<SourceBalance> breakdown, List<Purchase> purchases) {
    /** @param value consistent application snapshot
     * @return public financial projection */
    public static Student from(CreditEconomyQueryPort.Student value) {
      return new Student(new StudentIdentity(value.cohort(), value.student(), value.policy()), Balance.from(value.balance()),
          Acquired.from(value.acquired()), Restrictions.from(value.restrictions()), Reduction.from(value.reduction()),
          value.breakdown().stream().map(SourceBalance::from).toList(), value.purchases().stream().map(Purchase::from).toList());
    }
  }

  /** @param funding source category
   * @param acquisition free or purchased rights
   * @param backing backing state
   * @param reason public reason
   * @param restrictedAt recorded restriction time
   * @param assigned original assignment
   * @param consumed rights spent
   * @param reserved outstanding reservations
   * @param usable spendable rights
   * @param frozen restricted rights outside reservations */
  public record SourceBalance(String funding, String acquisition, String backing, String reason,
      @JsonProperty("restricted_at") Instant restrictedAt, String assigned, String consumed, String reserved,
      String usable, @JsonProperty("frozen_unreserved") String frozen) {
    static SourceBalance from(CreditEconomyQueryPort.SourceBalance value) {
      return new SourceBalance(value.funding(), value.acquisition(), value.backing(), value.reason(), value.restrictedAt(),
          value.assigned(), value.consumed(), value.reserved(), value.usable(), value.frozen());
    }
  }

  /** @param order commercial order reference
   * @param delivered historically delivered credits
   * @param withdrawn permanently removed credits
   * @param remaining outstanding purchased rights
   * @param eligible technical eligibility for withdrawal
   * @param disposition final disposition */
  public record Purchase(@JsonProperty("order_id") String order, String delivered, String withdrawn, String remaining,
      @JsonProperty("technically_eligible") boolean eligible, String disposition) {
    static Purchase from(CreditEconomyQueryPort.Purchase value) {
      return new Purchase(value.order(), value.delivered(), value.withdrawn(), value.remaining(), value.eligible(), value.disposition());
    }
  }

  /** @param cohort verified cohort
   * @param student authorized beneficiary
   * @param policy credits conversion identifier */
  public record StudentIdentity(@JsonProperty("course_cohort_id") UUID cohort, @JsonProperty("student_id") UUID student,
      @JsonProperty("policy_version") String policy) { }

  /** Accounting availability and usable backing are deliberately distinct.
   * @param assigned absolute assignment
   * @param consumed canonical financial consumption
   * @param reserved canonical financial reservations
   * @param available signed accounting availability
   * @param usable usable capacity after backing restrictions and obligations */
  public record Balance(String assigned, String consumed, String reserved, String available, String usable) {
    private static Balance from(CreditEconomyQueryPort.Balance value) {
      return new Balance(value.assigned(), value.consumed(), value.reserved(), value.available(), value.usable());
    }
  }

  /** Acquired allocation and pending rights, not a second balance.
   * @param gross gross acquired allocation
   * @param priorConsumption acquired amount covering prior consumption
   * @param reserved acquired rights held by existing reservations
   * @param free acquired unconsumed rights outside reservations
   * @param protectedTotal total pending purchased rights */
  public record Acquired(String gross, @JsonProperty("prior_consumption") String priorConsumption,
      String reserved, String free, @JsonProperty("protected_total") String protectedTotal) {
    private static Acquired from(CreditEconomyQueryPort.Acquired value) {
      return new Acquired(value.gross(), value.priorConsumption(), value.reserved(), value.free(), value.protectedTotal());
    }
  }

  /** Public restriction information excludes private backing evidence.
   * @param frozen restricted assigned capacity
   * @param purchasedFrozen restricted purchased rights
   * @param reason public restriction code, nullable
   * @param frozenUnreserved restricted rights outside reservations */
  public record Restrictions(String frozen, @JsonProperty("purchased_frozen") String purchasedFrozen, String reason,
      @JsonProperty("frozen_unreserved") String frozenUnreserved) {
    private static Restrictions from(CreditEconomyQueryPort.Restrictions value) {
      return new Restrictions(value.frozen(), value.purchasedFrozen(), value.reason(), value.frozenUnreserved());
    }
  }

  /** Materializable limits, accounting for purchased rights and obligations.
   * @param minimumAbsolute minimum admissible absolute assignment
   * @param maximum maximum materializable free reduction */
  public record Reduction(@JsonProperty("minimum_absolute") String minimumAbsolute, String maximum) {
    private static Reduction from(CreditEconomyQueryPort.Reduction value) {
      return new Reduction(value.minimumAbsolute(), value.maximum());
    }
  }

  /** Non-secret funding administration; no credential metadata or economic evidence.
   * @param identity source and responsible human
   * @param amounts requested and approved financing
   * @param state economic approval and backing */
  public record Source(@JsonUnwrapped SourceIdentity identity, @JsonUnwrapped SourceAmounts amounts, @JsonUnwrapped SourceState state) {
    /** @param value source visible to the authorized audience
     * @return public source state */
    public static Source from(CreditEconomyQueryPort.Source value) {
      return new Source(new SourceIdentity(value.id(), value.kind(), value.responsible()),
          new SourceAmounts(value.requested(), value.funded()),
          new SourceState(value.approval(), value.backing(), value.reason(), value.version()));
    }
  }

  /** @param id source identity
   * @param kind source category
   * @param responsible accountable human */
  public record SourceIdentity(UUID id, String kind, UUID responsible) { }

  /** @param requested requested financing
   * @param funded current authorized financing */
  public record SourceAmounts(String requested, String funded) { }

  /** @param approval economic approval state
   * @param backing backing state
   * @param reason public restriction reason
   * @param version optimistic source version */
  public record SourceState(String approval, String backing, String reason, long version) { }

  /** Configured economic limit and current utilization.
   * @param identity policy and subject identity
   * @param quota financing ceiling and utilization
   * @param version optimistic policy version */
  public record Policy(@JsonUnwrapped PolicyIdentity identity, @JsonUnwrapped PolicyQuota quota, long version) {
    /** @param value policy visible to the authorized economic administrator
     * @return public limit */
    public static Policy from(CreditEconomyQueryPort.Policy value) {
      return new Policy(new PolicyIdentity(value.id(), value.kind(), value.subject()),
          new PolicyQuota(value.limit(), value.used(), value.remaining()), value.version());
    }
  }

  /** @param id policy identity
   * @param kind cohort or verified backing group
   * @param subject policy subject identity */
  public record PolicyIdentity(UUID id, String kind, UUID subject) { }

  /** @param limit configured financing ceiling
   * @param used pending and approved utilization
   * @param remaining unused financing quota */
  public record PolicyQuota(String limit, String used, String remaining) { }

  /** @param id immutable posting identity, never a private command payload
   * @param operation public operation kind
   * @param dimension accounting dimension
   * @param amount signed exact credits
   * @param occurredAt durable posting time
   * @param domain AI domain that caused the posting, or explicit null */
  public record Movement(UUID id, String operation, String dimension, String amount, @JsonProperty("occurred_at") Instant occurredAt,
      @JsonInclude(JsonInclude.Include.ALWAYS) String domain) {
    /** @param value already privacy-filtered financial movement
     * @return public movement */
    public static Movement from(CreditEconomyQueryPort.Movement value) {
      return new Movement(value.id(), value.operation(), value.dimension(), value.amount(), value.occurredAt(), value.domain());
    }
  }
}
