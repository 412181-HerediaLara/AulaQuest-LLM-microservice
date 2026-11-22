package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.model.PendingEvaluationCount;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PendingEvaluationCountPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Cuenta intentos sin nota de un curso: diferidos o con la nota retenida por
 * la duda de la IA. Comparte el filtro de diferidos con el listado docente y
 * cuenta cada intento una sola vez aunque esté en ambas colas. */
@Repository
public class PendingEvaluationCountAdapter implements PendingEvaluationCountPort {
  /** Cantidad y fecha del más antiguo, en una sola consulta. */
  private static final String COUNT =
      "select count(distinct waiting.attempt_id) as pending, min(waiting.pending_since) as oldest"
          + " from (select d.attempt_id, d.created_at as pending_since"
          + TeacherEvaluationQueryAdapter.UNSCORED_DEFERRED
          // Una nota retenida todavía no llegó al alumno: sigue pendiente.
          + " union all select h.attempt_id, h.created_at as pending_since"
          + " from llm.evaluation_doubts h where h.course_cohort_id = ? and h.state = 'UNDER_REVIEW'"
          + " and h.organization_id is not distinct from coalesce(?::uuid, h.organization_id)) waiting";

  /** Acceso JDBC a la base del servicio. */
  private final JdbcTemplate jdbc;
  /** Contexto de organización verificado para contar intentos diferidos. */
  private final OrganizationScopeContext organizationScope;


  /** @param jdbcParam plantilla JDBC del datasource
   * @param organizationScopeParam context of the authenticated request */
  @Autowired
  public PendingEvaluationCountAdapter(
      JdbcTemplate jdbcParam, OrganizationScopeContext organizationScopeParam) {
    this.jdbc = jdbcParam;
    this.organizationScope = organizationScopeParam;
  }

  /** @param courseCohortId cohorte del curso
   * @return cantidad de intentos sin nota y fecha del más antiguo */
  @Override
  public PendingEvaluationCount countFor(UUID courseCohortId) {
    UUID organizationId = organizationScope.organizationFilter();
    return jdbc.queryForObject(
        COUNT,
        (rs, row) -> {
          OffsetDateTime oldest = rs.getObject("oldest", OffsetDateTime.class);
          return new PendingEvaluationCount(
              courseCohortId, rs.getLong("pending"), oldest == null ? null : oldest.toInstant());
        },
        courseCohortId,
        organizationId,
        courseCohortId,
        organizationId);
  }
}
