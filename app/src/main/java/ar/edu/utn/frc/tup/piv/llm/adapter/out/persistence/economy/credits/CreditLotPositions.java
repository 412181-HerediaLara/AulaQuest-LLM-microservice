package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.credits;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.credits.CreditLotAllocator;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** Usable fragments and signed source commitments, under the cohort lock. */
final class CreditLotPositions {
  /** Own database. */
  private final JdbcTemplate jdbc;

  CreditLotPositions(JdbcTemplate jdbcParam) {
    jdbc = jdbcParam;
  }

  List<CreditLotAllocator.Lot> student(UUID course, UUID student) {
    return jdbc.query("""
        select p.*,s.backing,s.approval,
          greatest(p.allocated_usd-p.consumed_usd-p.consumption_coverage_usd
            -p.reserved_usd-p.reservation_coverage_usd,0) free
        from llm.credit_lot_positions p join llm.credit_funding_sources s on s.id=p.source_id
        where p.course_cohort_id=? and p.student_id=?
        """, (rs, row) -> lot(rs, approved(rs)), course, student);
  }

  List<CreditLotAllocator.Lot> course(UUID course) {
    return jdbc.query("""
        select p.*,s.backing,s.approval,greatest(s.signed_free_usd,0) free
        from llm.credit_lot_positions p join llm.credit_source_positions s on s.source_id=p.source_id
        where p.course_cohort_id=? and p.student_id is null and p.cap_id is null
        """, (rs, row) -> lot(rs, approved(rs)), course);
  }

  BigDecimal courseAvailable(UUID course) {
    return jdbc.queryForObject("select greatest(coalesce(sum(case when backing='ACTIVE' and approval='APPROVED'"
        + " then greatest(signed_free_usd,0) else 0 end + least(signed_free_usd,0)),0),0)"
        + " from llm.credit_source_positions where course_cohort_id=?", BigDecimal.class, course);
  }

  BigDecimal studentAvailable(UUID course, UUID student) {
    return jdbc.queryForObject("""
        select greatest(coalesce(sum(case when s.backing='ACTIVE' and s.approval='APPROVED'
          then greatest(p.free,0) else 0 end + least(p.free,0)),0),0)
        from (select source_id,allocated_usd-consumed_usd-consumption_coverage_usd
          -reserved_usd-reservation_coverage_usd free from llm.credit_lot_positions
          where course_cohort_id=? and student_id=?) p join llm.credit_funding_sources s on s.id=p.source_id
        """, BigDecimal.class, course, student);
  }

  List<CreditLotAllocator.Lot> consumable(CreditFinancialFact fact, boolean course) {
    return jdbc.query("""
        select p.*,s.backing,s.approval,
          greatest(case when ? then s.signed_consumable_usd else p.allocated_usd-p.consumed_usd-p.consumption_coverage_usd end,0) free,
          s.backing='ACTIVE' eligible
        from llm.credit_lot_positions p join llm.credit_source_positions s on s.source_id=p.source_id
        where p.course_cohort_id=? and p.cap_id is null
          and ((? and p.student_id is null) or (not ? and p.student_id=?))
        """, (rs, row) -> lot(rs, rs.getBoolean("eligible") && approved(rs)), course,
        fact.course(), course, course, fact.student());
  }

  BigDecimal ownedFree(UUID lot) {
    return jdbc.queryForObject("select greatest(allocated_usd-consumed_usd-consumption_coverage_usd"
        + "-reserved_usd-reservation_coverage_usd,0) from llm.credit_lot_positions where id=?", BigDecimal.class, lot);
  }

  List<CreditLotAllocator.Lot> cap(UUID cap, boolean activeOnly) {
    return jdbc.query("select p.*,s.backing,s.approval,greatest(allocated_usd-reserved_usd,0) free"
        + " from llm.credit_lot_positions p join llm.credit_funding_sources s on s.id=p.source_id where p.cap_id=?",
        (rs, row) -> lot(rs, !activeOnly || approved(rs)), cap);
  }

  private static boolean approved(ResultSet row) throws SQLException {
    return "ACTIVE".equals(row.getString("backing")) && "APPROVED".equals(row.getString("approval"));
  }

  private static CreditLotAllocator.Lot lot(ResultSet row, boolean active) throws SQLException {
    return new CreditLotAllocator.Lot(row.getObject("id", UUID.class), row.getTimestamp("fifo_at").toInstant(),
        row.getLong("origin_funding_sequence"), row.getLong("origin_allocation_sequence"), row.getBigDecimal("free"), active);
  }

  BigDecimal unconsumed(UUID lot) {
    return jdbc.queryForObject("select greatest(allocated_usd-consumed_usd-consumption_coverage_usd,0)"
        + " from llm.credit_lot_positions where id=?", BigDecimal.class, lot);
  }

  BigDecimal uncoveredReserve(UUID lot) {
    return jdbc.queryForObject("select greatest(reserved_usd+reservation_coverage_usd"
        + "-greatest(allocated_usd-consumed_usd-consumption_coverage_usd,0),0)"
        + " from llm.credit_lot_positions where id=?", BigDecimal.class, lot);
  }

  UUID root(UUID lot) {
    return jdbc.queryForObject("select r.id from llm.credit_lots r where r.student_id is null and r.cap_id is null"
        + " and r.source_id=(select source_id from llm.credit_lots where id=?)", UUID.class, lot);
  }

  BigDecimal sourceFree(UUID lot) {
    return jdbc.queryForObject("select s.signed_free_usd from llm.credit_source_positions s"
        + " join llm.credit_lots l on l.source_id=s.source_id where l.id=?", BigDecimal.class, lot);
  }

  boolean loan(UUID lot) {
    return Boolean.TRUE.equals(jdbc.queryForObject("select p.acquisition='FREE' and p.allocated_usd=0"
        + " from llm.credit_lot_positions p where p.id=?", Boolean.class, lot));
  }

  UUID debt(UUID course, UUID student, UUID root) {
    if (student == null) {
      return root;
    }
    var existing = jdbc.queryForList("select l.id from llm.credit_lots l where l.course_cohort_id=? and l.student_id=?"
        + " and l.parent_id=? and l.acquisition='FREE' and not exists(select 1 from llm.credit_postings p"
        + " where p.lot_id=l.id and p.dimension='ALLOCATION' and p.delta_usd>0) order by l.fifo_sequence limit 1",
        UUID.class, course, student, root);
    if (!existing.isEmpty()) {
      return existing.getFirst();
    }
    UUID id = UUID.randomUUID();
    jdbc.update("insert into llm.credit_lots(id,course_cohort_id,source_id,parent_id,student_id,acquisition,fifo_at)"
        + " select ?,course_cohort_id,source_id,id,?,'FREE',fifo_at from llm.credit_lots where id=?", id, student, root);
    return id;
  }

  UUID legacy(UUID course, UUID student) {
    jdbc.update("insert into llm.credit_lots(course_cohort_id,source_id,student_id,acquisition,fifo_at)"
        + " select course_cohort_id,id,?,'LEGACY_UNKNOWN',funded_at from llm.credit_funding_sources"
        + " where course_cohort_id=? and kind='LEGACY_UNKNOWN' on conflict do nothing", student, course);
    return jdbc.queryForObject("select id from llm.credit_lots where course_cohort_id=?"
        + " and student_id is not distinct from ?::uuid and acquisition='LEGACY_UNKNOWN'", UUID.class, course, student);
  }

  boolean active(UUID lot) {
    return Boolean.TRUE.equals(jdbc.queryForObject("select s.backing='ACTIVE' and s.approval='APPROVED'"
        + " from llm.credit_lots l join llm.credit_funding_sources s on s.id=l.source_id where l.id=?", Boolean.class, lot));
  }

  boolean dispatchable(UUID lot, BigDecimal amount) {
    return Boolean.TRUE.equals(jdbc.queryForObject("""
        select s.backing='ACTIVE' and s.approval='APPROVED' and
          (case when p.student_id is null then s.signed_consumable_usd
            else p.allocated_usd-p.consumed_usd-p.consumption_coverage_usd end)>=?
        from llm.credit_lot_positions p join llm.credit_source_positions s on s.source_id=p.source_id
        where p.id=? and p.cap_id is null
        """, Boolean.class, amount, lot));
  }

  BigDecimal available(List<CreditLotAllocator.Lot> lots) {
    return lots.stream().filter(CreditLotAllocator.Lot::active).map(CreditLotAllocator.Lot::freeUsd)
        .reduce(BigDecimal.ZERO, BigDecimal::add);
  }
}
