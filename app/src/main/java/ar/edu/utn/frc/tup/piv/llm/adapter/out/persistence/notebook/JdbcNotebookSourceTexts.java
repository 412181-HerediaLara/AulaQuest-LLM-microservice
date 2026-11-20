package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookSourceTextPort;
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

  /** @param jdbcParam plantilla JDBC del datasource propio */
  public JdbcNotebookSourceTexts(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** {@inheritDoc} */
  @Override
  public List<NotebookPageText> fragments(UUID sourceId, UUID courseCohortId, UUID learnerId) {
    return jdbc.query("select page_number, content from llm.notebook_source_chunks"
        + " where source_id = ? and course_cohort_id = ? and learner_id = ?"
        + " order by page_number, chunk_index",
        (rs, n) -> new NotebookPageText(rs.getInt("page_number"), rs.getString("content")),
        sourceId, courseCohortId, learnerId);
  }
}
