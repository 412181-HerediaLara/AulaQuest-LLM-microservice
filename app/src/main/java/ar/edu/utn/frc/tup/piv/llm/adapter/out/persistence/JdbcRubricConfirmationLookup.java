package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.RubricConfirmationLookupPort;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** JDBC de la corrida que dejó una confirmación de rúbrica, por su clave. */
@Repository
public class JdbcRubricConfirmationLookup implements RubricConfirmationLookupPort {
  /** Acceso JDBC. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam acceso JDBC a la base propia del servicio */
  public JdbcRubricConfirmationLookup(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** {@inheritDoc} */
  @Override
  public Optional<ConfirmedRun> findByIdempotencyKey(UUID courseId, UUID idempotencyKey) {
    return jdbc.query("""
        select r.id, r.rubric_version_id, r.golden_set_version_id, r.state::text as state
        from llm.calibration_runs r where r.course_id = ? and r.idempotency_key = ?
        """,
        (rs, row) -> new ConfirmedRun(rs.getObject("id", UUID.class), rs.getObject("rubric_version_id", UUID.class),
            rs.getObject("golden_set_version_id", UUID.class), rs.getString("state")),
        courseId, idempotencyKey).stream().findFirst();
  }
}
