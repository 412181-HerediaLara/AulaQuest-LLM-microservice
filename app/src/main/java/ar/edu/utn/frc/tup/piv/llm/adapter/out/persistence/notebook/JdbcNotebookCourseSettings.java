package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookCourseSettingsPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext.OrganizationScopeUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.InteractionPeriod;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookCourseExtras;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookCoursePolicy.Overrides;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookFileLimits;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookInteractionRule;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Lo que fija el docente del cuaderno por curso en PostgreSQL (V293, V304, V329). */
@Repository
public class JdbcNotebookCourseSettings implements NotebookCourseSettingsPort {
  /** Columnas que se leen. */
  private static final String COLUMNS =
      "max_file_bytes, max_files, max_links_and_notes, interaction_limit, interaction_period, reset_day,"
      + " reset_hour, reset_minute, notebook_enabled, student_key_enabled, student_key_daily_limit, updated_by,"
      + " updated_at";

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;
  /** Organización del pedido. */
  private final OrganizationScopeContext organizations;

  /** @param jdbcParam plantilla JDBC del datasource propio
   * @param organizationsParam organización del pedido */
  public JdbcNotebookCourseSettings(JdbcTemplate jdbcParam, OrganizationScopeContext organizationsParam) {
    this.jdbc = jdbcParam;
    this.organizations = organizationsParam;
  }

  /** {@inheritDoc} */
  @Override
  public void lock(UUID courseCohortId) {
    jdbc.queryForList("select pg_advisory_xact_lock(hashtextextended(?, 0))", "notebook-settings:" + courseCohortId);
  }

  /** {@inheritDoc} */
  @Override
  public Optional<Stored> find(UUID courseCohortId) {
    return jdbc.query("select " + COLUMNS + " from llm.notebook_course_settings"
        + " where organization_id = ? and course_cohort_id = ?", (rs, n) -> map(rs),
        organizations.organizationFilter(), courseCohortId).stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public Stored save(UUID courseCohortId, Overrides overrides, UUID updatedBy) {
    var files = overrides.files();
    var interactions = overrides.interactions();
    var extras = overrides.extras();
    // El curso es de una sola organización: otra no pisa la fila ajena y
    // responde 404 como cualquier recurso de otra organización.
    return jdbc.query("insert into llm.notebook_course_settings (course_cohort_id, organization_id,"
        + " max_file_bytes, max_files, max_links_and_notes, interaction_limit, interaction_period, reset_day,"
        + " reset_hour, reset_minute, notebook_enabled, student_key_enabled, student_key_daily_limit, updated_by,"
        + " updated_at) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, now())"
        + " on conflict (course_cohort_id) do update set"
        + " max_file_bytes = excluded.max_file_bytes, max_files = excluded.max_files,"
        + " max_links_and_notes = excluded.max_links_and_notes,"
        + " interaction_limit = excluded.interaction_limit, interaction_period = excluded.interaction_period,"
        + " reset_day = excluded.reset_day, reset_hour = excluded.reset_hour, reset_minute = excluded.reset_minute,"
        + " notebook_enabled = excluded.notebook_enabled, student_key_enabled = excluded.student_key_enabled,"
        + " student_key_daily_limit = excluded.student_key_daily_limit,"
        + " updated_by = excluded.updated_by, updated_at = excluded.updated_at"
        + " where llm.notebook_course_settings.organization_id = excluded.organization_id"
        + " returning " + COLUMNS, (rs, n) -> map(rs), courseCohortId, organizations.organizationForWrite(),
        files.maxFileBytes(), files.maxFiles(), files.maxLinksAndNotes(), interactions.limit(),
        interactions.period() == null ? null : interactions.period().name(), extras.resetDay(),
        extras.resetHour(), extras.resetMinute(), extras.notebookEnabled(), extras.studentKeyEnabled(),
        extras.studentKeyDailyLimit(), updatedBy).stream().findFirst()
        .orElseThrow(OrganizationScopeUnavailableException::new);
  }

  /** {@inheritDoc} */
  @Override
  public boolean delete(UUID courseCohortId) {
    return jdbc.update("delete from llm.notebook_course_settings where organization_id = ?"
        + " and course_cohort_id = ?", organizations.organizationFilter(), courseCohortId) > 0;
  }

  private static Stored map(ResultSet rs) throws SQLException {
    var files = new NotebookFileLimits.Overrides(rs.getObject("max_file_bytes", Long.class),
        rs.getObject("max_files", Integer.class), rs.getObject("max_links_and_notes", Integer.class));
    String period = rs.getString("interaction_period");
    var interactions = new NotebookInteractionRule.Overrides(rs.getObject("interaction_limit", Integer.class),
        period == null ? null : InteractionPeriod.valueOf(period));
    var extras = new NotebookCourseExtras(rs.getObject("reset_day", Integer.class),
        rs.getObject("reset_hour", Integer.class), rs.getObject("reset_minute", Integer.class),
        rs.getObject("notebook_enabled", Boolean.class), rs.getObject("student_key_enabled", Boolean.class),
        rs.getObject("student_key_daily_limit", Integer.class));
    return new Stored(new Overrides(files, interactions, extras), rs.getObject("updated_by", UUID.class),
        rs.getObject("updated_at", OffsetDateTime.class));
  }
}
