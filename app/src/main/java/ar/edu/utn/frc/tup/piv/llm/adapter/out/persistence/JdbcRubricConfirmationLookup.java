package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.RubricConfirmationLookupPort;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Repository;

/** JDBC de la corrida que dejó una confirmación de rúbrica, por su clave. */
@Repository
public class JdbcRubricConfirmationLookup implements RubricConfirmationLookupPort {
  /** Origen que la confirmación deja en la línea de base del borrador. */
  private static final String CONFIRMATION_SOURCE = "rubric-authoring";
  /** Marca de la confirmación que solo carga casos.
   * Las corridas sin marca son de un bundle. */
  private static final String GOLDEN_SET_OPERATION = "golden-set";
  /** Acceso JDBC. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam acceso JDBC a la base propia del servicio */
  public JdbcRubricConfirmationLookup(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** {@inheritDoc} */
  @Override
  public void lockKey(UUID courseId, UUID idempotencyKey) {
    jdbc.query("select pg_advisory_xact_lock(hashtextextended(?, 0))", (RowCallbackHandler) rs -> { },
        "rubric-confirmation:" + courseId + ":" + idempotencyKey);
  }

  /** {@inheritDoc} */
  @Override
  public Optional<UUID> deploymentOf(UUID runId) {
    return jdbc.query("select model_deployment_id from llm.calibration_runs where id = ?",
        (rs, row) -> rs.getObject("model_deployment_id", UUID.class), runId).stream().filter(Objects::nonNull)
        .findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public Optional<ConfirmedRun> findByIdempotencyKey(UUID courseId, UUID idempotencyKey) {
    return jdbc.query("""
        select r.id, r.rubric_version_id, r.golden_set_version_id, r.state::text as state,
               coalesce(d.baseline ->> 'source' = ?, false) as from_confirmation,
               coalesce(d.baseline ->> 'operation' = ?, false) as golden_set_only
        from llm.calibration_runs r
        left join llm.calibration_drafts d on d.draft_id = r.calibration_draft_id
        where r.course_id = ? and r.idempotency_key = ?
        """,
        (rs, row) -> new ConfirmedRun(rs.getObject("id", UUID.class), rs.getObject("rubric_version_id", UUID.class),
            rs.getObject("golden_set_version_id", UUID.class), rs.getString("state"),
            rs.getBoolean("from_confirmation"), rs.getBoolean("golden_set_only")),
        CONFIRMATION_SOURCE, GOLDEN_SET_OPERATION, courseId, idempotencyKey).stream().findFirst();
  }
}
