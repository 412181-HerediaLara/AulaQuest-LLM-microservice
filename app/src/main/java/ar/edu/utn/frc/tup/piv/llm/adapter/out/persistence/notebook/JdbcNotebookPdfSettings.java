package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookPdfSettingsPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext.OrganizationScopeUnavailableException;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Límites del resumen en PDF en las configuraciones del cuaderno (V331). */
@Repository
public class JdbcNotebookPdfSettings implements NotebookPdfSettingsPort {
  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;
  /** Organización del pedido. */
  private final OrganizationScopeContext organizations;

  /** @param jdbcParam plantilla JDBC del datasource propio
   * @param organizationsParam organización del pedido */
  public JdbcNotebookPdfSettings(JdbcTemplate jdbcParam, OrganizationScopeContext organizationsParam) {
    this.jdbc = jdbcParam;
    this.organizations = organizationsParam;
  }

  /** {@inheritDoc} */
  @Override
  public Optional<Platform> platformForCourse(UUID courseCohortId) {
    return jdbc.query("select s.pdf_enabled, s.pdf_max_pages from llm.notebook_platform_settings s"
        + " join llm.course_organizations o on o.organization_id = s.organization_id where o.course_id = ?",
        (rs, n) -> new Platform(rs.getBoolean(1), rs.getInt(2)), courseCohortId).stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public Optional<Platform> platform(UUID organizationId) {
    return jdbc.query("select pdf_enabled, pdf_max_pages from llm.notebook_platform_settings"
        + " where organization_id = ?", (rs, n) -> new Platform(rs.getBoolean(1), rs.getInt(2)), organizationId)
        .stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public Optional<Saved> platformSaved(UUID organizationId) {
    return jdbc.query("select updated_at, updated_by from llm.notebook_platform_settings where organization_id = ?",
        (rs, n) -> new Saved(rs.getTimestamp(1).toInstant(), rs.getObject(2, UUID.class)), organizationId)
        .stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public Course course(UUID courseCohortId) {
    return jdbc.query("select pdf_enabled, pdf_max_pages, max_files from llm.notebook_course_settings"
        + " where organization_id = ? and course_cohort_id = ?",
        (rs, n) -> new Course(rs.getObject("pdf_enabled", Boolean.class), rs.getObject("pdf_max_pages", Integer.class),
            rs.getObject("max_files", Integer.class)),
        organizations.organizationFilter(), courseCohortId).stream().findFirst().orElse(Course.NONE);
  }

  /** {@inheritDoc} */
  @Override
  public void saveCourse(UUID courseCohortId, Course values, UUID actor) {
    // El curso es de una sola organización: otra no pisa la fila ajena y
    // responde 404 como cualquier recurso de otra organización.
    int written = jdbc.update("insert into llm.notebook_course_settings (course_cohort_id, organization_id,"
        + " pdf_enabled, pdf_max_pages, max_files, updated_by, updated_at) values (?, ?, ?, ?, ?, ?, now())"
        + " on conflict (course_cohort_id) do update set pdf_enabled = excluded.pdf_enabled,"
        + " pdf_max_pages = excluded.pdf_max_pages, max_files = excluded.max_files,"
        + " updated_by = excluded.updated_by, updated_at = excluded.updated_at"
        + " where llm.notebook_course_settings.organization_id = excluded.organization_id",
        courseCohortId, organizations.organizationForWrite(), values.pdfEnabled(), values.pdfMaxPages(),
        values.maxFiles(), actor);
    if (written == 0) {
      throw new OrganizationScopeUnavailableException();
    }
  }

  /** {@inheritDoc} */
  @Override
  public boolean savePlatform(UUID organizationId, Platform values, UUID actor) {
    return jdbc.update("update llm.notebook_platform_settings set pdf_enabled = ?, pdf_max_pages = ?,"
        + " updated_by = ?, updated_at = now() where organization_id = ?",
        values.pdfEnabled(), values.pdfMaxPages(), actor, organizationId) > 0;
  }
}
