package ar.edu.utn.frc.tup.piv.llm.application.worker;

import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Claims deferred cascade tasks and closes them idempotently by course/key. */
@Component
public final class CalibrationCascadeWorker {
  /** Task queue access. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam task queue access */
  public CalibrationCascadeWorker(JdbcTemplate jdbcParam) {
    jdbc = jdbcParam;
  }

  /** Processes one ready task.
   * @return processed key or empty */
  public Optional<UUID> processNext() {
    var task = jdbc.query(
        "select task_id,idempotency_key from llm.calibration_cascade_tasks "
            + "where state in ('PENDING_GLOBAL_ACTIVATION','READY') order by created_at "
            + "for update skip locked limit 1",
        (rs, row) -> new Task(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class)));
    if (task.isEmpty()) {
      return Optional.empty();
    }
    Task claimed = task.getFirst();
    int updated = jdbc.update(
        "update llm.calibration_cascade_tasks set state='COMPLETED' "
            + "where task_id=? and state in ('PENDING_GLOBAL_ACTIVATION','READY')",
        claimed.id());
    return updated == 0 ? Optional.empty() : Optional.of(claimed.idempotencyKey());
  }

  private record Task(UUID id, UUID idempotencyKey) { }
}
