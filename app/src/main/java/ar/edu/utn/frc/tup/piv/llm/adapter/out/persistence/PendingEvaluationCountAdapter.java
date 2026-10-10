package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.model.PendingEvaluationCount;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PendingEvaluationCountPort;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Cuenta los intentos sin nota de un curso con el mismo criterio que el
 * listado docente ({@link TeacherEvaluationQueryAdapter#UNSCORED_DEFERRED}).
 * Usa el índice por cohorte de {@code deferred_evaluations}. Cuando la US
 * #4463 active la compuerta de calibración, acá se suma el conteo de
 * {@code pending_evaluations}. */
@Repository
public class PendingEvaluationCountAdapter implements PendingEvaluationCountPort {
  /** Cantidad y fecha del más antiguo, en una sola consulta. */
  private static final String COUNT =
      "select count(*) as pending, min(d.created_at) as oldest"
          + TeacherEvaluationQueryAdapter.UNSCORED_DEFERRED;

  /** Acceso JDBC a la base del servicio. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam plantilla JDBC del datasource */
  public PendingEvaluationCountAdapter(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** @param courseCohortId cohorte del curso
   * @return cantidad de intentos sin nota y fecha del más antiguo */
  @Override
  public PendingEvaluationCount countFor(UUID courseCohortId) {
    return jdbc.queryForObject(
        COUNT,
        (rs, row) -> {
          OffsetDateTime oldest = rs.getObject("oldest", OffsetDateTime.class);
          return new PendingEvaluationCount(
              courseCohortId, rs.getLong("pending"), oldest == null ? null : oldest.toInstant());
        },
        courseCohortId);
  }
}
