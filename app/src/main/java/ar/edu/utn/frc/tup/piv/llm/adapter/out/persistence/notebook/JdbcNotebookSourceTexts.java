package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookSourceTextPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookPageText;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Fragmentos leídos de una fuente propia, en PostgreSQL (V271). */
@Repository
public class JdbcNotebookSourceTexts implements NotebookSourceTextPort {
  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;
  /** Organización del pedido. */
  private final OrganizationScopeContext organizations;

  /** @param jdbcParam plantilla JDBC del datasource propio
   * @param organizationsParam organización del pedido */
  public JdbcNotebookSourceTexts(JdbcTemplate jdbcParam, OrganizationScopeContext organizationsParam) {
    this.jdbc = jdbcParam;
    this.organizations = organizationsParam;
  }

  /** {@inheritDoc} */
  @Override
  public List<NotebookPageText> fragments(UUID sourceId, UUID courseCohortId, UUID learnerId) {
    return jdbc.query("select c.page_number, c.content from llm.notebook_source_chunks c"
        + " join llm.notebook_sources s on s.id = c.source_id"
        + " where s.organization_id = ? and c.source_id = ? and c.course_cohort_id = ? and c.learner_id = ?"
        + " order by c.page_number, c.chunk_index",
        (rs, n) -> new NotebookPageText(rs.getInt("page_number"), rs.getString("content")),
        organizations.organizationFilter(), sourceId, courseCohortId, learnerId);
  }
}
