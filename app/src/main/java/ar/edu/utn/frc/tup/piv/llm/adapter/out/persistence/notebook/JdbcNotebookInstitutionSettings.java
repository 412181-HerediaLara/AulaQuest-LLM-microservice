package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookInstitutionPolicyPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookInstitutionSettingsPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.notebook.NotebookInstitutionDefaults;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.InteractionPeriod;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookCoursePolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookFileLimits;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookInstitutionPolicy;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookInteractionRule;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookResetTime;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Lo que fija el ADMIN del cuaderno, una fila por organización (V303). Sin
 * fila rigen los valores del servicio. */
@Repository
public class JdbcNotebookInstitutionSettings implements NotebookInstitutionSettingsPort,
    NotebookInstitutionPolicyPort {
  /** Columnas que se leen. */
  private static final String COLUMNS = "s.notebook_enabled, s.student_key_enabled, s.interaction_period,"
      + " s.reset_day, s.reset_hour, s.reset_minute, s.interaction_limit, s.max_files, s.max_file_bytes,"
      + " s.max_links_and_notes, s.ceiling_daily, s.ceiling_weekly, s.ceiling_monthly, s.ceiling_max_files,"
      + " s.ceiling_file_bytes, s.ceiling_links_and_notes, s.student_key_daily_limit, s.updated_by, s.updated_at";

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;
  /** Valores del servicio, sin fila guardada. */
  private final NotebookInstitutionDefaults defaults;

  /** @param jdbcParam plantilla JDBC del datasource propio
   * @param defaultsParam valores del servicio */
  public JdbcNotebookInstitutionSettings(JdbcTemplate jdbcParam, NotebookInstitutionDefaults defaultsParam) {
    this.jdbc = jdbcParam;
    this.defaults = defaultsParam;
  }

  /** {@inheritDoc} */
  @Override
  public NotebookInstitutionPolicy forCourse(UUID courseCohortId) {
    return jdbc.query("select " + COLUMNS + " from llm.notebook_platform_settings s"
        + " join llm.course_organizations o on o.organization_id = s.organization_id where o.course_id = ?",
        (rs, n) -> map(rs), courseCohortId).stream().findFirst().map(Stored::policy)
        .orElseGet(defaults::fallback);
  }

  /** {@inheritDoc} */
  @Override
  public Optional<Stored> find(UUID organizationId) {
    return jdbc.query("select " + COLUMNS + " from llm.notebook_platform_settings s where s.organization_id = ?",
        (rs, n) -> map(rs), organizationId).stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public Stored save(UUID organizationId, NotebookInstitutionPolicy policy, UUID actor, boolean keepOwnKeyDaily) {
    var rule = policy.defaults().interactions();
    var files = policy.defaults().files();
    var bounds = policy.bounds();
    var ceilings = bounds.interactionCeilings();
    var reset = policy.reset();
    return jdbc.query("insert into llm.notebook_platform_settings as s (organization_id, notebook_enabled,"
        + " student_key_enabled, interaction_period, reset_day, reset_hour, reset_minute, interaction_limit,"
        + " max_files, max_file_bytes, max_links_and_notes, ceiling_daily, ceiling_weekly, ceiling_monthly,"
        + " ceiling_max_files, ceiling_file_bytes, ceiling_links_and_notes, student_key_daily_limit, updated_by,"
        + " updated_at) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, now())"
        + " on conflict (organization_id) do update set notebook_enabled = excluded.notebook_enabled,"
        + " student_key_enabled = excluded.student_key_enabled, interaction_period = excluded.interaction_period,"
        + " reset_day = excluded.reset_day, reset_hour = excluded.reset_hour,"
        + " reset_minute = excluded.reset_minute, interaction_limit = excluded.interaction_limit,"
        + " max_files = excluded.max_files, max_file_bytes = excluded.max_file_bytes,"
        + " max_links_and_notes = excluded.max_links_and_notes,"
        + " ceiling_daily = excluded.ceiling_daily,"
        + " ceiling_weekly = excluded.ceiling_weekly, ceiling_monthly = excluded.ceiling_monthly,"
        + " ceiling_max_files = excluded.ceiling_max_files, ceiling_file_bytes = excluded.ceiling_file_bytes,"
        + " ceiling_links_and_notes = excluded.ceiling_links_and_notes,"
        // Sin el tope en el pedido se conserva el de la fila, aunque otro ADMIN
        // lo haya cambiado mientras tanto.
        + " student_key_daily_limit = case when ? then s.student_key_daily_limit"
        + " else excluded.student_key_daily_limit end,"
        + " updated_by = excluded.updated_by, updated_at = excluded.updated_at returning " + COLUMNS,
        (rs, n) -> map(rs), organizationId, policy.switches().notebookEnabled(),
        policy.switches().studentKeyAllowed(), rule.period().name(), reset.day(), reset.hour(), reset.minute(),
        rule.limit(), files.maxFiles(), files.maxFileBytes(), files.maxLinksAndNotes(),
        ceilings.get(InteractionPeriod.DAILY), ceilings.get(InteractionPeriod.WEEKLY),
        ceilings.get(InteractionPeriod.MONTHLY), bounds.fileCeiling().maxFiles(),
        bounds.fileCeiling().maxFileBytes(), bounds.fileCeiling().maxLinksAndNotes(),
        policy.switches().studentKeyDailyLimit(), actor, keepOwnKeyDaily).getFirst();
  }

  /** {@inheritDoc} */
  @Override
  public List<UUID> customizedCourses(UUID organizationId) {
    return jdbc.queryForList("select course_cohort_id from llm.notebook_course_settings"
        + " where organization_id = ? order by course_cohort_id", UUID.class, organizationId);
  }

  private Stored map(ResultSet rs) throws SQLException {
    var rule = new NotebookInteractionRule(rs.getInt("interaction_limit"),
        InteractionPeriod.valueOf(rs.getString("interaction_period")));
    var ceilings = Map.of(InteractionPeriod.DAILY, rs.getInt("ceiling_daily"),
        InteractionPeriod.WEEKLY, rs.getInt("ceiling_weekly"), InteractionPeriod.MONTHLY, rs.getInt("ceiling_monthly"));
    var bounds = new NotebookInstitutionPolicy.Bounds(
        new NotebookFileLimits(rs.getLong("ceiling_file_bytes"), rs.getInt("ceiling_max_files"),
            rs.getInt("ceiling_links_and_notes")), ceilings,
        defaults.interactionDefaults(rule, ceilings));
    var policy = new NotebookInstitutionPolicy(
        new NotebookInstitutionPolicy.Switches(rs.getBoolean("notebook_enabled"), rs.getBoolean("student_key_enabled"),
            rs.getInt("student_key_daily_limit")),
        new NotebookCoursePolicy(new NotebookFileLimits(rs.getLong("max_file_bytes"), rs.getInt("max_files"),
            rs.getInt("max_links_and_notes")), rule),
        new NotebookResetTime(rs.getObject("reset_day", Integer.class), rs.getInt("reset_hour"),
            rs.getInt("reset_minute")), bounds);
    return new Stored(policy, rs.getObject("updated_by", UUID.class), rs.getObject("updated_at", OffsetDateTime.class));
  }
}
