package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.credits;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.EconomicFailure;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** Canonical facts and their original positive journal segments. */
final class CreditFactStore {
  /** Accounting dimension or reference. */
  private static final String COVERAGE = "_COVERAGE";
  /** Fixed operation fact kind. */
  private static final String FIXED = "FIXED";
  /** Reservation posting dimension. */
  private static final String RESERVATION = "RESERVATION";
  /** Reservation coverage posting dimension. */
  private static final String RESERVATION_COVERAGE = "RESERVATION_COVERAGE";
  /** Reservation and consumption fragments, including reassigned coverage. */
  private static final String SEGMENT_QUERY = """
        select * from (
          select p.id segment,p.id original,p.lot_id,p.lot_id original_lot,false covered,p.sequence original_sequence,
            p.sequence segment_sequence,p.delta_usd+coalesce((select sum(c.delta_usd) from llm.credit_postings c
              where c.related_posting_id=p.id and c.lot_id=p.lot_id
                and ((c.dimension=? and c.delta_usd<0) or c.dimension=?)),0) remaining
          from llm.credit_postings p where p.course_cohort_id=? and p.reference_type=? and p.reference_id=?
            and p.dimension=? and p.delta_usd>0
          union all
          select p.id,o.id,p.lot_id,o.lot_id,true,o.sequence,p.sequence,
            p.delta_usd+coalesce((select sum(c.delta_usd) from llm.credit_postings c
              where c.related_posting_id=p.id and c.dimension=? and c.delta_usd<0),0)
          from llm.credit_postings p join llm.credit_postings o on o.id=p.related_posting_id
          where p.course_cohort_id=? and p.reference_type=? and p.reference_id=? and p.dimension=? and p.delta_usd>0
            and o.dimension=? and p.lot_id<>o.lot_id
        ) fragments where remaining>0
        """;
  /** Own database in the caller's transaction. */
  private final JdbcTemplate jdbc;

  CreditFactStore(JdbcTemplate jdbcParam) {
    jdbc = jdbcParam;
  }

  List<CreditFinancialFact> all(UUID course) {
    return jdbc.query("select * from llm.credit_canonical_facts where course_cohort_id=? order by occurred_at,reference_type,reference_id",
        (rs, row) -> fact(rs), course);
  }

  boolean fixedBackingAvailable(UUID course, UUID operation, BigDecimal amount) {
    return Boolean.TRUE.equals(jdbc.queryForObject("""
        select case when not exists (
          select 1 from llm.credit_economy_cohorts where course_cohort_id=? and mode='MANAGED'
        ) then true when not exists (
          select 1 from llm.credit_canonical_facts where course_cohort_id=? and reference_type='FIXED' and reference_id=?
        ) then false else (
          select coalesce(sum(held.amount),0)=?
            and coalesce(sum(held.amount) filter(where s.approval='APPROVED' and s.backing='ACTIVE' and p.cap_id is null
              and (case when p.student_id is null then s.signed_consumable_usd
                else p.allocated_usd-p.consumed_usd-p.consumption_coverage_usd end)>=held.amount),0)=?
        from (select lot_id,sum(remaining) amount from (
        """ + SEGMENT_QUERY + """
        ) segments group by lot_id) held
        left join llm.credit_lot_positions p on p.id=held.lot_id
        left join llm.credit_source_positions s on s.source_id=p.source_id
        ) end
        """, Boolean.class, course, course, operation, amount, amount,
        RESERVATION, RESERVATION_COVERAGE, course, FIXED, operation, RESERVATION,
        RESERVATION_COVERAGE, course, FIXED, operation, RESERVATION_COVERAGE, RESERVATION));
  }

  List<CreditFinancialFact> changed() {
    return jdbc.query("""
        select f.* from llm.credit_canonical_facts f join (
          select distinct (v->>'course')::uuid course,(v->>'reference')::uuid reference,v->>'kind' kind
          from jsonb_array_elements(coalesce(nullif(current_setting('llm.credit_changed',true),''),'[]')::jsonb) v
        ) c on f.course_cohort_id=c.course and f.reference_id=c.reference and f.reference_type=c.kind
        order by f.course_cohort_id,f.occurred_at,f.reference_type,f.reference_id
        """, (rs, row) -> fact(rs));
  }

  List<CreditFinancialFact> reserved(UUID course, UUID student) {
    return jdbc.query("""
        select f.* from llm.credit_canonical_facts f where f.course_cohort_id=?
          and f.student_id is not distinct from ?::uuid and (f.reservation_usd>0 or exists(
            select 1 from llm.credit_postings p where p.course_cohort_id=f.course_cohort_id
              and p.reference_type=f.reference_type and p.reference_id=f.reference_id and p.dimension='RESERVATION'
            group by p.reference_type,p.reference_id having sum(p.delta_usd)>0))
        order by f.occurred_at,f.reference_type,f.reference_id
        """, (rs, row) -> fact(rs), course, student);
  }

  BigDecimal current(CreditFinancialFact fact, String dimension) {
    return jdbc.queryForObject("select coalesce(sum(delta_usd),0) from llm.credit_postings"
        + " where course_cohort_id=? and reference_type=? and reference_id=? and dimension=?", BigDecimal.class,
        fact.course(), fact.reference().kind(), fact.reference().id(), dimension);
  }

  List<Segment> segments(CreditFinancialFact fact, String dimension, boolean reverse) {
    String coverage = dimension + COVERAGE;
    var result = jdbc.query(SEGMENT_QUERY + " order by original_sequence,covered,segment_sequence",
        (rs, row) -> new Segment(rs.getObject("segment", UUID.class), rs.getObject("original", UUID.class),
            rs.getObject("lot_id", UUID.class), rs.getObject("original_lot", UUID.class), rs.getBoolean("covered"),
            rs.getBigDecimal("remaining")), dimension, coverage, fact.course(), fact.reference().kind(), fact.reference().id(),
        dimension, coverage, fact.course(), fact.reference().kind(), fact.reference().id(), coverage, dimension);
    return reverse ? result.reversed() : result;
  }

  Used take(CreditRecording recording, CreditFinancialFact fact, String dimension, Segment segment, BigDecimal amount) {
    if (amount.signum() <= 0 || amount.compareTo(segment.remaining()) > 0) {
      throw new EconomicFailure(EconomicFailure.Reason.INVALID_EVIDENCE);
    }
    var ref = fact.reference();
    if (segment.covered()) {
      recording.post(segment.lot(), dimension + COVERAGE, amount.negate(), ref.kind(), ref.id(), segment.id());
      recording.post(segment.originalLot(), dimension + COVERAGE, amount, ref.kind(), ref.id(), segment.original());
    }
    recording.post(segment.originalLot(), dimension, amount.negate(), ref.kind(), ref.id(), segment.original());
    return new Used(segment.lot(), segment.id(), amount);
  }

  void cover(CreditRecording recording, CreditFinancialFact fact, String dimension, Segment segment,
      UUID destination, BigDecimal amount) {
    if (destination.equals(segment.lot()) || amount.signum() <= 0 || amount.compareTo(segment.remaining()) > 0) {
      throw new EconomicFailure(EconomicFailure.Reason.INVALID_EVIDENCE);
    }
    String coverage = dimension + COVERAGE;
    var ref = fact.reference();
    recording.post(segment.lot(), coverage, amount.negate(), ref.kind(), ref.id(), segment.id());
    recording.post(destination, coverage, amount, ref.kind(), ref.id(), segment.original());
  }

  private static CreditFinancialFact fact(ResultSet rs) throws SQLException {
    return new CreditFinancialFact(rs.getObject("course_cohort_id", UUID.class), rs.getObject("student_id", UUID.class),
        new CreditFinancialFact.Reference(rs.getString("reference_type"), rs.getObject("reference_id", UUID.class),
            rs.getObject("parent_reference", UUID.class), rs.getTimestamp("occurred_at").toInstant()),
        new CreditFinancialFact.Amounts(rs.getBigDecimal("consumption_usd"), rs.getBigDecimal("reservation_usd")),
        new CreditFinancialFact.Trace(rs.getString("request_id"), rs.getString("traceparent")));
  }

  record Segment(UUID id, UUID original, UUID lot, UUID originalLot, boolean covered, BigDecimal remaining) { }

  record Used(UUID lot, UUID segment, BigDecimal amount) { }
}
