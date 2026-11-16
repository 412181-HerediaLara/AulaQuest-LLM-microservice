package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.economy.credits;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CheckpointRejectedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CreditProvenancePort;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** Checkpoint is explicit; construction and reads never enroll a cohort. */
@Component
public final class JdbcCreditProvenanceAdapter implements CreditProvenancePort {
  /** SQLSTATE of the CHECK violation raised by credit_import_cohort. */
  private static final String CHECK_VIOLATION = "23514";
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
    try {
      transactions.executeWithoutResult(status -> {
        requireCheckpointable(checkpoint);
        jdbc.queryForObject("select llm.credit_import_cohort(?,?,?,?,?)", Object.class,
            checkpoint.scope().courseCohortId(), checkpoint.scope().organizationId(),
            checkpoint.evidenceReference(), checkpoint.requestId(), checkpoint.traceparent());
      });
    } catch (DataIntegrityViolationException raced) {
      // Another checkpoint won between the check and the function: classify
      // against what it left. Same reference is a replay; anything else that
      // is not a named precondition stays an integrity error (500).
      if (!checkViolation(raced) || !Boolean.TRUE.equals(transactions.execute(status -> requireCheckpointable(checkpoint)))) {
        throw raced;
      }
    }
  }

  // Same preconditions and order as credit_import_cohort (V202), checked
  // first so they reach the caller as a named conflict.
  // Returns true when the same checkpoint already exists (replay).
  private boolean requireCheckpointable(Checkpoint checkpoint) {
    var scope = checkpoint.scope();
    if (!Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from llm.course_organizations"
        + " where course_id=? and organization_id=?)", Boolean.class, scope.courseCohortId(), scope.organizationId()))) {
      throw new CheckpointRejectedException(CheckpointRejectedException.Reason.ORGANIZATION_UNVERIFIED);
    }
    var existing = jdbc.query("select organization_id, checkpoint_reference from llm.credit_economy_cohorts"
        + " where course_cohort_id=?", (rs, row) -> rs.getObject("organization_id", UUID.class).equals(scope.organizationId())
        && rs.getString("checkpoint_reference").equals(checkpoint.evidenceReference()), scope.courseCohortId());
    if (!existing.isEmpty() && !existing.getFirst()) {
      throw new CheckpointRejectedException(CheckpointRejectedException.Reason.REFERENCE_CONFLICT);
    }
    return !existing.isEmpty();
  }

  private static boolean checkViolation(DataIntegrityViolationException failure) {
    return failure.getMostSpecificCause() instanceof SQLException sql && CHECK_VIOLATION.equals(sql.getSQLState());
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
