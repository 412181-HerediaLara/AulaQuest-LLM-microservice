package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.credits;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.credits.CreditLotAllocator;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.credits.ProtectedAllocation;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** Joins every allocation writer's transaction and existing cohort lock. */
public final class CreditAllocationJournal {
  /** Accounting dimension or reference. */
  private static final String RESERVATION = "RESERVATION";
  /** Accounting dimension or reference. */
  private static final String ALLOCATION = "ALLOCATION";
  /** Own database. */
  private final JdbcTemplate jdbc;
  /** Financial fragments. */
  private final CreditLotPositions positions;
  /** Canonical financial facts. */
  private final CreditFactStore facts;

  /** @param jdbcParam canonical writer's database */
  public CreditAllocationJournal(JdbcTemplate jdbcParam) {
    jdbc = jdbcParam;
    positions = new CreditLotPositions(jdbc);
    facts = new CreditFactStore(jdbc);
  }

  /** @param course locked cohort
   * @param student allocation beneficiary
   * @param total new absolute allocation
   * @param reference canonical allocation identity
   * @param actor caller with its real correlation (AUTO_INITIAL: initiator) */
  public void change(UUID course, UUID student, BigDecimal total, UUID reference, CallerIdentity actor) {
    if (!managed(course)) {
      CreditRecording.bindTracking(jdbc, actor);
      return;
    }
    var ledger = new CreditLedgerJournal(jdbc);
    ledger.begin();
    ledger.prepare(course);
    BigDecimal previous = jdbc.queryForObject("select coalesce(sum(allocated_usd),0) from llm.credit_lot_positions"
        + " where course_cohort_id=? and student_id=?", BigDecimal.class, course, student);
    BigDecimal delta = total.subtract(previous);
    var recording = new CreditRecording(jdbc, course, "credits.allocation", actor == null ? null : actor.requestId(),
        actor == null ? null : actor.traceparent(), actor);
    if (delta.signum() > 0) {
      grant(recording, course, student, delta, reference);
    } else if (delta.signum() < 0) {
      reduce(recording, course, student, previous, delta.negate(), reference);
    }
  }

  /** @param course cohort
   * @return whether source-aware writing is mandatory */
  public boolean managed(UUID course) {
    return Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from llm.credit_economy_cohorts"
        + " where course_cohort_id=? and mode='MANAGED')", Boolean.class, course));
  }

  private void grant(CreditRecording recording, UUID course, UUID student, BigDecimal requested, UUID reference) {
    BigDecimal remaining = requested;
    for (String dimension : List.of("CONSUMPTION", RESERVATION)) {
      for (var fact : facts.all(course).stream().filter(value -> student.equals(value.student())).toList()) {
        remaining = grantCovered(recording, fact, dimension, remaining, reference);
      }
    }
    if (remaining.signum() == 0) {
      return;
    }
    if (positions.courseAvailable(course).compareTo(remaining) < 0) {
      throw new EconomicFailure(EconomicFailure.Reason.INSUFFICIENT_BALANCE);
    }
    for (var fragment : CreditLotAllocator.reserve(positions.course(course), remaining)) {
      UUID lot = lot(course, student, fragment.lotId());
      recording.post(lot, ALLOCATION, fragment.amountUsd(), ALLOCATION, reference, null);
      cover(recording, course, student, lot, fragment.amountUsd());
    }
  }

  private BigDecimal grantCovered(CreditRecording recording, CreditFinancialFact fact, String dimension,
      BigDecimal requested, UUID reference) {
    BigDecimal remaining = requested;
    for (var segment : facts.segments(fact, dimension, false)) {
          BigDecimal debt = uncovered(segment.lot(), dimension).min(segment.remaining())
              .min(sourceObligation(fact, segment.lot(), dimension));
          BigDecimal funded = debt.add(positions.sourceFree(segment.lot()).min(BigDecimal.ZERO)).max(BigDecimal.ZERO);
          boolean usable = "CONSUMPTION".equals(dimension) || positions.active(segment.lot());
          BigDecimal amount = usable ? remaining.min(funded) : BigDecimal.ZERO;
          if (amount.signum() > 0) {
            UUID lot = lot(fact.course(), fact.student(), positions.root(segment.lot()));
            recording.post(lot, ALLOCATION, amount, ALLOCATION, reference, null);
            facts.cover(recording, fact, dimension, segment, lot, amount);
            remaining = remaining.subtract(amount);
          }
    }
    return remaining;
  }

  private BigDecimal sourceObligation(CreditFinancialFact fact, UUID lot, String dimension) {
    return sourceObligation(fact, lot, dimension, null);
  }

  private BigDecimal sourceObligation(CreditFinancialFact fact, UUID lot, String dimension, UUID receivingLot) {
    // The acquired assignment will cover this obligation. Counting it
    // before linking coverage hides debt when both lots share a source.
    return jdbc.queryForObject("select greatest(sum(consumed_usd+consumption_coverage_usd"
        + (RESERVATION.equals(dimension) ? "+reserved_usd+reservation_coverage_usd" : "")
        + "+case when acquisition in ('DIRECT_PURCHASE','AUCTION') then greatest(allocated_usd-consumed_usd"
        + "-consumption_coverage_usd-reserved_usd-reservation_coverage_usd,0) else 0 end"
        + "-allocated_usd),0) from llm.credit_lot_positions where student_id=?"
        + " and source_id=(select source_id from llm.credit_lots where id=?) and id is distinct from ?::uuid",
        BigDecimal.class, fact.student(), lot, receivingLot);
  }

  void cover(CreditRecording recording, UUID course, UUID student, UUID destination, BigDecimal available) {
    BigDecimal remaining = available;
    for (String dimension : List.of("CONSUMPTION", RESERVATION)) {
      for (var fact : facts.all(course).stream().filter(value -> student.equals(value.student())).toList()) {
        for (var segment : facts.segments(fact, dimension, false)) {
          if (destination.equals(segment.lot())) {
            continue;
          }
          BigDecimal amount = remaining.min(segment.remaining()).min(uncovered(segment.lot(), dimension))
              .min(sourceObligation(fact, segment.lot(), dimension, destination));
          if (amount.signum() > 0) {
            facts.cover(recording, fact, dimension, segment, destination, amount);
            remaining = remaining.subtract(amount);
          }
        }
      }
    }
  }

  private BigDecimal uncovered(UUID lot, String dimension) {
    return jdbc.queryForObject("select greatest(consumed_usd+consumption_coverage_usd"
        + (RESERVATION.equals(dimension) ? "+reserved_usd+reservation_coverage_usd" : "")
        + "-allocated_usd,0)"
        + (RESERVATION.equals(dimension) ? "-greatest(consumed_usd+consumption_coverage_usd-allocated_usd,0)" : "")
        + " from llm.credit_lot_positions where id=?", BigDecimal.class, lot);
  }

  private void reduce(CreditRecording recording, UUID course, UUID student, BigDecimal previous, BigDecimal amount, UUID reference) {
    BigDecimal minimum = jdbc.queryForObject("select coalesce(sum(consumed_usd+reserved_usd),0)"
        + "+coalesce(sum(greatest(allocated_usd-consumed_usd-consumption_coverage_usd-reserved_usd-reservation_coverage_usd,0))"
        + " filter(where acquisition in ('DIRECT_PURCHASE','AUCTION')),0) from llm.credit_lot_positions"
        + " where course_cohort_id=? and student_id=?", BigDecimal.class, course, student);
    var reducible = jdbc.queryForList("select id from llm.credit_lots where course_cohort_id=? and student_id=?"
        + " and acquisition in ('FREE','LEGACY_UNKNOWN')", UUID.class, course, student);
    var lots = positions.student(course, student).stream().filter(value -> reducible.contains(value.id()))
        .map(value -> new CreditLotAllocator.Lot(value.id(), value.fundedAt(), value.fundingSequence(), value.lotSequence(),
            value.freeUsd(), true)).toList();
    if (ProtectedAllocation.maximumReduction(previous, minimum, positions.available(lots)).compareTo(amount) < 0) {
      throw new EconomicFailure(EconomicFailure.Reason.INSUFFICIENT_BALANCE);
    }
    for (var fragment : CreditLotAllocator.withdraw(lots, amount)) {
      recording.post(fragment.lotId(), ALLOCATION, fragment.amountUsd().negate(), ALLOCATION, reference, null);
    }
  }

  private UUID lot(UUID course, UUID student, UUID root) {
    UUID id = UUID.randomUUID();
    jdbc.update("insert into llm.credit_lots(id,course_cohort_id,source_id,parent_id,student_id,acquisition,fifo_at)"
        + " select ?,?,source_id,id,?,'FREE',fifo_at from llm.credit_lots where id=?", id, course, student, root);
    return id;
  }
}
