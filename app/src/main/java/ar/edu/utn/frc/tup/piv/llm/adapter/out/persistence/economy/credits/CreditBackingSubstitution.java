package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.credits;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ResourceChangedSignals;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.FundingBackingPort.Substitution;
import java.math.BigDecimal;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** Financial command boundary. */
final class CreditBackingSubstitution {
  /** Accounting dimension or reference. */
  private static final String RESERVATION = "RESERVATION";
  /** Accounting dimension or reference. */
  private static final String BACKING_SUBSTITUTION = "BACKING_SUBSTITUTION";
  /** Canonical transaction. */
  private final JdbcTemplate jdbc;
  /** Existing reservations and their anchors. */
  private final CreditFactStore facts;

  CreditBackingSubstitution(JdbcTemplate jdbcParam) {
    jdbc = jdbcParam;
    facts = new CreditFactStore(jdbc);
  }

  void apply(Substitution change, UUID command) {
    var scope = change.context().checkpoint().scope();
    var sources = jdbc.queryForList("select s.*,p.funding_usd from llm.credit_funding_sources s"
        + " join llm.credit_source_positions p on p.source_id=s.id where s.id=? and s.course_cohort_id=?"
        + " and s.organization_id=? and s.kind='TEACHER' and s.approval='APPROVED' and s.backing in ('FROZEN','REVIEW_REQUIRED')"
        + " and s.version=?", change.source(), scope.courseCohortId(), scope.organizationId(), change.sourceVersion());
    BigDecimal consumed = jdbc.queryForObject("select coalesce(sum(consumed_usd+consumption_coverage_usd),0)"
        + " from llm.credit_lot_positions where source_id=?", BigDecimal.class, change.source());
    if (sources.isEmpty() || ((BigDecimal) sources.getFirst().get("funding_usd")).subtract(consumed).compareTo(change.amountUsd()) < 0) {
      throw new IllegalStateException("Replacement exceeds pending teacher backing or source version changed");
    }
    UUID source = UUID.randomUUID();
    UUID root = UUID.randomUUID();
    jdbc.update("insert into llm.credit_funding_sources(id,course_cohort_id,organization_id,kind,responsible_user_id,"
        + "requested_usd,approval,backing,evidence_reference) values (?,?,?,'ADMIN',?,?,'APPROVED','ACTIVE',?)",
        source, scope.courseCohortId(), scope.organizationId(), change.context().actor(), change.amountUsd(),
        change.context().checkpoint().evidenceReference());
    ResourceChangedSignals.credits(jdbc, scope.courseCohortId());
    UUID oldRoot = jdbc.queryForObject("select id from llm.credit_lots where source_id=? and student_id is null and cap_id is null",
        UUID.class, change.source());
    jdbc.update("insert into llm.credit_lots(id,course_cohort_id,source_id,parent_id,acquisition,fifo_at)"
        + " select ?,course_cohort_id,?,id,'FREE',fifo_at from llm.credit_lots where id=?", root, source, oldRoot);
    var recording = new CreditRecording(jdbc, scope.courseCohortId(), command);
    recording.post(oldRoot, "FUNDING", change.amountUsd().negate(), BACKING_SUBSTITUTION, source, null);
    recording.post(oldRoot, "RETIREMENT", change.amountUsd(), BACKING_SUBSTITUTION, source, null);
    recording.post(root, "FUNDING", change.amountUsd(), BACKING_SUBSTITUTION, change.source(), null);
    BigDecimal remaining = change.amountUsd();
    var lots = jdbc.query("select *,greatest(allocated_usd-consumed_usd-consumption_coverage_usd,0) pending"
        + " from llm.credit_lot_positions where source_id=? and (student_id is not null or cap_id is not null)"
        + " order by fifo_at,origin_funding_sequence,origin_allocation_sequence,fifo_sequence",
        (rs, row) -> new Pending(rs.getObject("id", UUID.class), rs.getObject("student_id", UUID.class),
            rs.getObject("cap_id", UUID.class), rs.getBigDecimal("pending")), change.source());
    for (var lot : lots) {
      BigDecimal amount = remaining.min(lot.amount());
      if (amount.signum() > 0) {
        UUID replacement = copy(lot.id(), source);
        recording.post(lot.id(), "ALLOCATION", amount.negate(), BACKING_SUBSTITUTION, source, null);
        recording.post(replacement, "ALLOCATION", amount, BACKING_SUBSTITUTION, change.source(), null);
        moveReserved(recording, scope.courseCohortId(), lot, replacement, amount);
        remaining = remaining.subtract(amount);
      }
    }
    moveUnassigned(recording, change, source, root, remaining);
    // Unassigned capacity remains in the new root.
    jdbc.update("update llm.credit_funding_sources s set version=version+1,evidence_reference=?,"
        + "backing=case when (select funding_usd from llm.credit_source_positions where source_id=s.id)=0"
        + " then 'RETIRED' else backing end where id=?",
        change.context().checkpoint().evidenceReference(), change.source());
    jdbc.update("update llm.credit_economy_cohorts set version=version+1 where course_cohort_id=?", scope.courseCohortId());
    BigDecimal oldFree = jdbc.queryForObject("select signed_free_usd from llm.credit_source_positions where source_id=?",
        BigDecimal.class, change.source());
    if (oldFree.signum() < 0) {
      throw new IllegalStateException("Unassigned exposed backing requires explicit reconciliation before substitution");
    }
  }

  private void moveUnassigned(CreditRecording recording, Substitution change, UUID source, UUID root, BigDecimal maximum) {
    BigDecimal remaining = maximum;
    var positions = new CreditLotPositions(jdbc);
    for (var fact : facts.all(change.context().checkpoint().scope().courseCohortId())) {
      for (var segment : facts.segments(fact, RESERVATION, false)) {
        UUID originalSource = jdbc.queryForObject("select source_id from llm.credit_lots where id=?", UUID.class, segment.lot());
        BigDecimal uncovered = fact.student() == null ? segment.remaining() : positions.uncoveredReserve(segment.lot());
        BigDecimal amount = remaining.min(segment.remaining()).min(uncovered);
        if (change.source().equals(originalSource) && amount.signum() > 0) {
          UUID replacement = fact.student() == null ? root : copy(segment.lot(), source);
          facts.cover(recording, fact, RESERVATION, segment, replacement, amount);
          remaining = remaining.subtract(amount);
        }
      }
    }
  }

  private UUID copy(UUID old, UUID source) {
    UUID id = UUID.randomUUID();
    jdbc.update("insert into llm.credit_lots(id,course_cohort_id,source_id,parent_id,student_id,cap_id,order_id,acquisition,fifo_at)"
        + " select ?,course_cohort_id,?,id,student_id,cap_id,order_id,acquisition,fifo_at"
        + " from llm.credit_lots where id=?", id, source, old);
    return id;
  }

  private void moveReserved(CreditRecording recording, UUID course, Pending lot, UUID replacement, BigDecimal maximum) {
    BigDecimal remaining = maximum;
    if (lot.student() != null) {
      moveStudentReserved(recording, course, lot, replacement, maximum);
      return;
    }
      var held = jdbc.query("select reference_id,sum(delta_usd) amount from llm.credit_postings where lot_id=?"
          + " and dimension='RESERVATION' and reference_type='MARKET_ORDER' group by reference_id having sum(delta_usd)>0"
          + " order by min(sequence),reference_id",
          (rs, row) -> java.util.Map.entry(rs.getObject("reference_id", UUID.class), rs.getBigDecimal("amount")), lot.id());
      for (var hold : held) {
        BigDecimal amount = remaining.min(hold.getValue());
        if (amount.signum() > 0) {
          recording.post(lot.id(), RESERVATION, amount.negate(), "MARKET_ORDER", hold.getKey(), null);
          recording.post(replacement, RESERVATION, amount, "MARKET_ORDER", hold.getKey(), null);
          remaining = remaining.subtract(amount);
        }
      }
  }

  private void moveStudentReserved(CreditRecording recording, UUID course, Pending lot, UUID replacement, BigDecimal maximum) {
    BigDecimal remaining = maximum;
      for (var fact : facts.reserved(course, lot.student())) {
        for (var segment : facts.segments(fact, RESERVATION, false)) {
          BigDecimal amount = remaining.min(segment.remaining());
          if (segment.lot().equals(lot.id()) && amount.signum() > 0) {
            facts.cover(recording, fact, RESERVATION, segment, replacement, amount);
            remaining = remaining.subtract(amount);
          }
        }
      }
  }

  /** @param id original lot
   * @param student beneficiary, if assigned
   * @param cap financial cap, if committed
   * @param amount pending unconsumed allocation */
  private record Pending(UUID id, UUID student, UUID cap, BigDecimal amount) { }
}
