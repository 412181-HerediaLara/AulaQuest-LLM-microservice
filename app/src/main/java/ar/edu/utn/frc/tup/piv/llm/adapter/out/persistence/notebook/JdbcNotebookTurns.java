package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookTurnPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Estado de las preguntas del cuaderno en PostgreSQL (V282). Cada cambio de
 * estado es un solo {@code UPDATE} o {@code INSERT ... ON CONFLICT} con la
 * condición {@code status = 'RUNNING'}, así que Postgres decide cuál de dos
 * pedidos simultáneos llega primero. Toda consulta filtra por organización,
 * curso y alumno. */
@Repository
public class JdbcNotebookTurns implements NotebookTurnPort {
  /** Filtro del dueño y la clave. */
  private static final String KEY = " where organization_id = ? and course_cohort_id = ? and learner_id = ?"
      + " and request_key = ?";
  /** Alta con el estado que sigue. */
  private static final String INSERT = "insert into llm.notebook_turns (organization_id, course_cohort_id,"
      + " learner_id, request_key, status) values (?, ?, ?, ?, ?)";
  /** Choque con la misma pregunta. */
  private static final String CONFLICT = " on conflict (organization_id, course_cohort_id, learner_id, request_key)";
  /** Una pregunta que ya terminó vuelve a empezar. */
  private static final String RESTART = CONFLICT + " do update set status = 'RUNNING', updated_at = now()"
      + " where llm.notebook_turns.status = 'DONE' returning status";
  /** Solo una pregunta en curso se cancela. */
  private static final String CANCEL_SQL = CONFLICT + " do update set status = 'CANCELLED', updated_at = now()"
      + " where llm.notebook_turns.status = 'RUNNING' returning status";
  /** Lo que se limpia de más de un día. */
  private static final String PURGE = "delete from llm.notebook_turns where organization_id = ?"
      + " and created_at < now() - interval '1 day'";
  /** Estado guardado de una pregunta. */
  private static final String STATUS_SQL = "select status from llm.notebook_turns" + KEY;
  /** Estado: se está respondiendo. */
  private static final String RUNNING = "RUNNING";
  /** Milisegundos de un segundo, para el plazo de la toma. */
  private static final double MILLIS_PER_SECOND = 1000.0;
  /** Estado: el alumno la canceló. */
  private static final String CANCELLED = "CANCELLED";

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;
  /** Organización del pedido. */
  private final OrganizationScopeContext organizations;

  /** @param jdbcParam plantilla JDBC del datasource propio
   * @param organizationsParam organización del pedido */
  public JdbcNotebookTurns(JdbcTemplate jdbcParam, OrganizationScopeContext organizationsParam) {
    this.jdbc = jdbcParam;
    this.organizations = organizationsParam;
  }

  /** {@inheritDoc} */
  @Override
  public Status begin(UUID courseCohortId, UUID learnerId, UUID key) {
    UUID organization = organizations.organizationForWrite();
    jdbc.update(PURGE, organization);
    jdbc.queryForList(INSERT + RESTART, String.class, organization, courseCohortId, learnerId, key, RUNNING);
    return CANCELLED.equals(status(courseCohortId, learnerId, key)) ? Status.CANCELLED : Status.RUNNING;
  }

  /** {@inheritDoc} */
  @Override
  public boolean isCancelled(UUID courseCohortId, UUID learnerId, UUID key) {
    return CANCELLED.equals(status(courseCohortId, learnerId, key));
  }

  /** {@inheritDoc} */
  @Override
  public boolean complete(UUID courseCohortId, UUID learnerId, UUID key) {
    int done = jdbc.update("update llm.notebook_turns set status = 'DONE', updated_at = now()" + KEY
        + " and status = 'RUNNING'", organizations.organizationFilter(), courseCohortId, learnerId, key);
    return done > 0 || !isCancelled(courseCohortId, learnerId, key);
  }

  /** {@inheritDoc} */
  @Override
  public Status cancel(UUID courseCohortId, UUID learnerId, UUID key) {
    var changed = jdbc.queryForList(INSERT + CANCEL_SQL, String.class, organizations.organizationForWrite(),
        courseCohortId, learnerId, key, CANCELLED);
    if (!changed.isEmpty()) {
      return Status.CANCELLED;
    }
    return CANCELLED.equals(status(courseCohortId, learnerId, key)) ? Status.CANCELLED : Status.DONE;
  }

  // updated_at en el futuro marca la toma: solo una actualización a la vez la
  // pasa de "libre" (en el pasado) a tomada, y vence sola si nadie la suelta.
  /** {@inheritDoc} */
  @Override
  public boolean claim(UUID courseCohortId, UUID learnerId, UUID key, java.time.Duration lease) {
    return jdbc.update("update llm.notebook_turns set updated_at = now() + make_interval(secs => ?)" + KEY
        + " and status = 'RUNNING' and updated_at <= now()", lease.toMillis() / MILLIS_PER_SECOND,
        organizations.organizationFilter(), courseCohortId, learnerId, key) > 0;
  }

  /** {@inheritDoc} */
  @Override
  public void release(UUID courseCohortId, UUID learnerId, UUID key) {
    jdbc.update("update llm.notebook_turns set updated_at = now()" + KEY + " and status = 'RUNNING'",
        organizations.organizationFilter(), courseCohortId, learnerId, key);
  }

  private String status(UUID courseCohortId, UUID learnerId, UUID key) {
    return jdbc.queryForList(STATUS_SQL, String.class, organizations.organizationFilter(), courseCohortId, learnerId, key)
        .stream().findFirst().orElse(null);
  }
}
