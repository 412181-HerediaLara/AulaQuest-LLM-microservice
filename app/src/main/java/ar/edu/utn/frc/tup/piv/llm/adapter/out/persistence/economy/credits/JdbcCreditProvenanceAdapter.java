package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.credits;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CreditProvenancePort;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** Checkpoint is explicit; construction and reads never enroll a cohort. */
@Component
public final class JdbcCreditProvenanceAdapter implements CreditProvenancePort {
  /** Own database. */
  private final JdbcTemplate jdbc;
  /** Atomic cutover, sharing advisory cohort locks with the ledger. */
  private final TransactionTemplate transactions;

  /** @param jdbcParam own database
   * @param manager own transaction manager */
  public JdbcCreditProvenanceAdapter(JdbcTemplate jdbcParam, PlatformTransactionManager manager) {
    jdbc = jdbcParam;
    transactions = new TransactionTemplate(manager);
    transactions.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
  }

  @Override
  public void checkpoint(Checkpoint checkpoint) {
    transactions.executeWithoutResult(status -> jdbc.queryForObject(
        "select llm.credit_import_cohort(?,?,?,?,?)", Object.class,
        checkpoint.scope().courseCohortId(), checkpoint.scope().organizationId(),
        checkpoint.evidenceReference(), checkpoint.requestId(), checkpoint.traceparent()));
  }

  @Override
  public List<Position> positions(Scope scope) {
    return List.copyOf(jdbc.query("""
        select p.*, s.backing from llm.credit_lot_positions p
        join llm.credit_funding_sources s on s.id=p.source_id
        where p.course_cohort_id=? and s.organization_id=?
        order by p.fifo_at,p.origin_funding_sequence,p.origin_allocation_sequence,p.id
        """, (rs, row) -> new Position(
            new Identity(rs.getObject("id", UUID.class), rs.getObject("source_id", UUID.class),
                rs.getObject("student_id", UUID.class), rs.getString("acquisition"),
                rs.getString("backing"), rs.getTimestamp("fifo_at").toInstant()),
            rs.getBigDecimal("funding_usd"), rs.getBigDecimal("allocated_usd"),
            rs.getBigDecimal("consumed_usd"), rs.getBigDecimal("reserved_usd")),
        scope.courseCohortId(), scope.organizationId()));
  }
}
