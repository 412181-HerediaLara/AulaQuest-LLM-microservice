package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.credits;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.credits.CreditDrawdown;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.credits.CreditFactDelta;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.credits.CreditLotAllocator;
import java.math.BigDecimal;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Attributes existing financial facts; never dispatches or records physical cost. */
public final class CreditLedgerJournal {
  /** Request envelope reference. */
  private static final String REQUEST = "REQUEST";
  /** Historical opening reference. */
  private static final String OPENING = "OPENING";
  /** Canonical consumption dimension. */
  private static final String CONSUMPTION = "CONSUMPTION";
  /** Canonical reservation dimension. */
  private static final String RESERVATION = "RESERVATION";
  /** Own database. */
  private final JdbcTemplate jdbc;
  /** Canonical facts and linked segments. */
  private final CreditFactStore facts;
  /** Usable lots and source commitments. */
  private final CreditLotPositions positions;
  /** Reservation collateral in the same transaction. */
  private final CreditReservationBacking backing;

  /** @param jdbcParam own database, joining the canonical transaction */
  public CreditLedgerJournal(JdbcTemplate jdbcParam) {
    jdbc = jdbcParam;
    facts = new CreditFactStore(jdbc);
    positions = new CreditLotPositions(jdbc);
    backing = new CreditReservationBacking(jdbc);
  }

  /** Marks an upgraded writer; deferred database reconciliation remains mandatory. */
  public void begin() {
    requireTransaction();
    jdbc.queryForObject("select set_config('llm.credit_writer','LEDGER_V1',true)", String.class);
  }

  /** Rechecks the existing FIXED hold under the caller's cohort lock before authorizing a new attempt.
   * @param course locked cohort
   * @param operation canonical operation
   * @param amount amount held for the operation */
  public void requireFixedBacking(UUID course, UUID operation, BigDecimal amount) {
    if (amount.signum() == 0 || !Boolean.TRUE.equals(jdbc.queryForObject(
        "select exists(select 1 from llm.credit_economy_cohorts where course_cohort_id=? and mode='MANAGED')",
        Boolean.class, course))) {
      return;
    }
    var fact = facts.fixed(course, operation);
    Map<UUID, BigDecimal> held = new HashMap<>();
    for (var segment : facts.segments(fact, RESERVATION, false)) {
      held.merge(segment.lot(), segment.remaining(), BigDecimal::add);
    }
    BigDecimal total = held.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
    if (total.compareTo(amount) != 0 || held.entrySet().stream().anyMatch(fragment ->
        !positions.dispatchable(fragment.getKey(), fragment.getValue()))) {
      throw failure(EconomicFailure.Reason.INSUFFICIENT_BALANCE);
    }
  }

  /** @param course already locked cohort, before canonical mutation */
  public void prepare(UUID course) {
    // One round trip on the inference path: writer flag and pending opening together.
    if (!Boolean.TRUE.equals(jdbc.queryForObject("select coalesce(current_setting('llm.credit_writer',true),'')"
        + "='LEDGER_V1' and exists(select 1 from llm.credit_economy_cohorts"
        + " where course_cohort_id=? and mode='MANAGED' and not attribution_ready)", Boolean.class, course))) {
      return;
    }
    requireTransaction();
    if (!Boolean.TRUE.equals(jdbc.queryForObject("select llm.credit_positions_match(?)", Boolean.class, course))) {
      throw failure(EconomicFailure.Reason.INVALID_EVIDENCE);
    }
    var opening = new CreditRecording(jdbc, course, "credits.attribution.opening", null, null);
    var previous = jdbc.query("""
        select p.lot_id,p.dimension,p.reference_type,p.reference_id,sum(p.delta_usd) amount,s.kind
        from llm.credit_postings p join llm.credit_lots l on l.id=p.lot_id
        join llm.credit_funding_sources s on s.id=l.source_id
        where p.course_cohort_id=? and l.cap_id is null and p.dimension in ('CONSUMPTION','RESERVATION')
        group by p.lot_id,p.dimension,p.reference_type,p.reference_id,s.kind having sum(p.delta_usd)<>0
        """, (rs, row) -> new Opening(rs.getObject("lot_id", UUID.class), rs.getString("dimension"),
            rs.getString("reference_type"), rs.getObject("reference_id", UUID.class), rs.getBigDecimal("amount"), rs.getString("kind")),
        course);
    for (var value : previous) {
      if (!"LEGACY_UNKNOWN".equals(value.sourceKind()) || isCanonical(value.referenceType())) {
        throw failure(EconomicFailure.Reason.INVALID_EVIDENCE);
      }
      opening.post(value.lot(), value.dimension(), value.amount().negate(), value.referenceType(), value.reference(), null);
    }
    for (var fact : facts.all(course)) {
      if (fact.amounts().consumed().signum() != 0 || fact.amounts().reserved().signum() != 0) {
        UUID lot = positions.legacy(course, fact.student());
        opening.post(lot, CONSUMPTION, fact.amounts().consumed(), fact.reference().kind(), fact.reference().id(), null);
        opening.post(lot, RESERVATION, fact.amounts().reserved(), fact.reference().kind(), fact.reference().id(), null);
      }
    }
    jdbc.update("update llm.credit_economy_cohorts set attribution_ready=true where course_cohort_id=?", course);
  }

  /** Applies all canonical deltas before the same transaction commits. */
  public void flush() {
    // One round trip: the queue only counts for an upgraded writer (null otherwise).
    String queued = jdbc.queryForObject("select case when coalesce(current_setting('llm.credit_writer',true),'')"
        + "='LEDGER_V1' then coalesce(current_setting('llm.credit_changed',true),'') end", String.class);
    if (queued == null) {
      return;
    }
    requireTransaction();
    if (queued.isBlank() || "[]".equals(queued)) {
      return;
    }
    var changed = facts.changed();
    Map<String, Deque<CreditFactStore.Used>> refunds = new HashMap<>();
    Map<UUID, Deque<CreditFactStore.Used>> transfers = new HashMap<>();
    for (var fact : changed) {
      applyConsumption(fact, refunds);
    }
    for (var fact : changed) {
      applyRelease(fact, transfers);
    }
    for (var fact : changed) {
      BigDecimal required = CreditFactDelta.missingReservation(fact.amounts().reserved(), facts.current(fact, RESERVATION));
      if (required.signum() > 0) {
        var recording = recording(fact);
        required = restore(recording, fact, refunds.get(key(fact)), required, false);
        required = restore(recording, fact, transfers.get(fact.reference().parent()), required, true);
        reserve(recording, fact, required);
      }
      backing.reconcile(fact.course(), fact.student());
    }
    jdbc.queryForObject("select set_config('llm.credit_changed','[]',true)", String.class);
  }

  private void applyConsumption(CreditFinancialFact fact, Map<String, Deque<CreditFactStore.Used>> refunds) {
      var recording = recording(fact);
      BigDecimal delta = CreditFactDelta.consumption(fact.amounts().consumed(), facts.current(fact, CONSUMPTION));
      CreditFactDelta.requireCanonical(fact.amounts().consumed(), fact.amounts().reserved());
      if (delta.signum() < 0) {
        refunds.put(key(fact), new ArrayDeque<>(remove(recording, fact, CONSUMPTION, delta.negate(), true)));
      } else if (delta.signum() > 0) {
        consume(recording, fact, delta);
      }
      backing.reconcile(fact.course(), fact.student());
  }

  private void applyRelease(CreditFinancialFact fact, Map<UUID, Deque<CreditFactStore.Used>> transfers) {
      BigDecimal released = CreditFactDelta.release(facts.current(fact, RESERVATION), fact.amounts().reserved());
      if (released.signum() > 0) {
        var used = remove(recording(fact), fact, RESERVATION, released, false);
        if (REQUEST.equals(fact.reference().kind())) {
          transfers.put(fact.reference().id(), new ArrayDeque<>(used));
        }
      }
  }

  private void consume(CreditRecording recording, CreditFinancialFact fact, BigDecimal required) {
    if (OPENING.equals(fact.reference().kind())) {
      post(recording, fact, positions.legacy(fact.course(), fact.student()), CONSUMPTION, required, null);
      return;
    }
    // Order: own reservation (up to the lot's unconsumed), free usable
    // capacity, any reservation segment left (an exposed hold settles
    // even if frozen), course debt from active lots, a legacy deficit.
    BigDecimal remaining = CreditDrawdown.drain(facts.segments(fact, RESERVATION, false), required,
        segment -> fact.student() == null ? segment.remaining() : segment.remaining().min(positions.unconsumed(segment.lot())),
        (segment, amount) -> consumeReserved(recording, fact, segment, amount));
    remaining = spendFree(recording, fact, remaining, false);
    backing.reconcile(fact.course(), fact.student());
    remaining = CreditDrawdown.drain(facts.segments(fact, RESERVATION, false), remaining,
        CreditFactStore.Segment::remaining, (segment, amount) -> consumeReserved(recording, fact, segment, amount));
    if (remaining.signum() > 0 && fact.student() != null) {
      remaining = spendFree(recording, fact, remaining, true);
    }
    if (remaining.signum() > 0) {
      post(recording, fact, positions.legacy(fact.course(), fact.student()), CONSUMPTION, remaining, null);
    }
  }

  private void consumeReserved(CreditRecording recording, CreditFinancialFact fact, CreditFactStore.Segment segment,
      BigDecimal amount) {
    var used = facts.take(recording, fact, RESERVATION, segment, amount);
    post(recording, fact, used.lot(), CONSUMPTION, amount, used.segment());
  }

  private BigDecimal spendFree(CreditRecording recording, CreditFinancialFact fact, BigDecimal required, boolean courseDebt) {
    if (required.signum() == 0) {
      return required;
    }
    boolean course = courseDebt || fact.student() == null;
    var lots = positions.consumable(fact, course);
    if (courseDebt) {
      lots = lots.stream().filter(lot -> positions.active(lot.id())).toList();
    }
    BigDecimal available = positions.available(lots);
    BigDecimal amount = required.min(available);
    for (var fragment : CreditLotAllocator.reserve(lots, amount)) {
      UUID lot = courseDebt ? positions.debt(fact.course(), fact.student(), fragment.lotId()) : fragment.lotId();
      post(recording, fact, lot, CONSUMPTION, fragment.amountUsd(), null);
    }
    return required.subtract(amount);
  }

  private void reserve(CreditRecording recording, CreditFinancialFact fact, BigDecimal required) {
    if (required.signum() == 0) {
      return;
    }
    var lots = fact.student() == null ? positions.course(fact.course()) : positions.student(fact.course(), fact.student());
    BigDecimal available = fact.student() == null ? positions.courseAvailable(fact.course())
        : positions.studentAvailable(fact.course(), fact.student());
    if (available.compareTo(required) < 0) {
      throw failure(EconomicFailure.Reason.INSUFFICIENT_BALANCE);
    }
    for (var fragment : CreditLotAllocator.reserve(lots, required)) {
      post(recording, fact, fragment.lotId(), RESERVATION, fragment.amountUsd(), null);
    }
  }

  private BigDecimal restore(CreditRecording recording, CreditFinancialFact fact, Deque<CreditFactStore.Used> released,
      BigDecimal required, boolean newDispatch) {
    BigDecimal remaining = required;
    while (released != null && !released.isEmpty() && remaining.signum() > 0) {
      var segment = released.removeFirst();
      if (newDispatch && !positions.active(segment.lot())) {
        throw failure(EconomicFailure.Reason.INSUFFICIENT_BALANCE);
      }
      BigDecimal amount = remaining.min(segment.amount());
      if (newDispatch && fact.student() != null && positions.ownedFree(segment.lot()).compareTo(amount) < 0) {
        throw failure(EconomicFailure.Reason.INSUFFICIENT_BALANCE);
      }
      post(recording, fact, segment.lot(), RESERVATION, amount, segment.segment());
      remaining = remaining.subtract(amount);
      if (amount.compareTo(segment.amount()) < 0) {
        released.addFirst(new CreditFactStore.Used(segment.lot(), segment.segment(), segment.amount().subtract(amount)));
      }
    }
    return remaining;
  }

  private List<CreditFactStore.Used> remove(CreditRecording recording, CreditFinancialFact fact, String dimension,
      BigDecimal amount, boolean reverse) {
    List<CreditFactStore.Used> result = new ArrayList<>();
    CreditDrawdown.drainExactly(facts.segments(fact, dimension, reverse), amount, CreditFactStore.Segment::remaining,
        (segment, selected) -> result.add(facts.take(recording, fact, dimension, segment, selected)));
    return result;
  }

  private CreditRecording recording(CreditFinancialFact fact) {
    return new CreditRecording(jdbc, fact.course(), "credits.ledger.attributed", fact.trace().request(), fact.trace().traceparent());
  }

  private static void post(CreditRecording recording, CreditFinancialFact fact, UUID lot, String dimension,
      BigDecimal amount, UUID related) {
    recording.post(lot, dimension, amount, fact.reference().kind(), fact.reference().id(), related);
  }

  private static String key(CreditFinancialFact fact) {
    return fact.reference().kind() + ":" + fact.reference().id();
  }

  private static boolean isCanonical(String type) {
    return List.of("OPENING", "FIXED", "REQUEST", "ATTEMPT").contains(type);
  }

  private static void requireTransaction() {
    if (!TransactionSynchronizationManager.isActualTransactionActive()) {
      throw new IllegalStateException("Credit attribution requires the canonical financial transaction");
    }
  }

  private static EconomicFailure failure(EconomicFailure.Reason reason) {
    return new EconomicFailure(reason);
  }

  private record Opening(UUID lot, String dimension, String referenceType, UUID reference, BigDecimal amount, String sourceKind) { }
}
