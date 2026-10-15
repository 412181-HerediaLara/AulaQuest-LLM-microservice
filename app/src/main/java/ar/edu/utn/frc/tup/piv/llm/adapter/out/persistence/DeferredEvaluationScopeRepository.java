package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.DeferredEvaluationScopePort;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Lee el alcance persistido de un intento sin cargar transcripciones. */
@Repository
public class DeferredEvaluationScopeRepository implements DeferredEvaluationScopePort {

  /** Acceso a la base exclusiva de llm-service. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam acceso JDBC a la base propia */
  public DeferredEvaluationScopeRepository(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** {@inheritDoc} */
  @Override
  public Optional<UUID> findCourseCohortId(UUID attemptId) {
    return jdbc.query("""
        select course_cohort_id from llm.deferred_evaluations where attempt_id = ?
        """, (rs, row) -> rs.getObject("course_cohort_id", UUID.class), attemptId)
        .stream().findFirst();
  }
}
