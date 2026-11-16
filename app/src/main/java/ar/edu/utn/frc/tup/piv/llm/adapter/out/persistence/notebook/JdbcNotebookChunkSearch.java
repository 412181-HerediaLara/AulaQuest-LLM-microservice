package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookChunkSearchPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import com.pgvector.PGvector;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Búsqueda vectorial sobre las fuentes propias del alumno en PostgreSQL
 * con pgvector (V266). */
@Repository
public class JdbcNotebookChunkSearch implements NotebookChunkSearchPort {

  /** Capacidad inicial del SQL armado. */
  private static final int SQL_INITIAL_CAPACITY = 600;
  /** Plantilla JDBC del módulo. */
  private final JdbcTemplate jdbc;
  /** Organización activa, que acota cada consulta. */
  private final OrganizationScopeContext organizations;

  /** @param jdbcParam plantilla JDBC
   * @param organizationsParam contexto de organización */
  public JdbcNotebookChunkSearch(JdbcTemplate jdbcParam, OrganizationScopeContext organizationsParam) {
    this.jdbc = jdbcParam;
    this.organizations = organizationsParam;
  }

  /** {@inheritDoc} */
  @Override
  public List<DocumentChunk> search(Query query) {
    UUID courseCohortId = query.courseCohortId();
    UUID learnerId = query.learnerId();
    float[] queryVector = query.queryVector();
    int topK = query.topK();
    Set<UUID> allowedSources = query.allowedSources();
    String embeddingModel = query.embeddingModel();
    if (topK <= 0 || queryVector == null || (allowedSources != null && allowedSources.isEmpty())) {
      return List.of();
    }
    PGvector vector = new PGvector(queryVector);
    var args = new ArrayList<Object>();
    args.add(vector);
    args.add(organizations.organizationFilter());
    args.add(courseCohortId);
    args.add(learnerId);
    args.add(embeddingModel);
    args.add(embeddingModel);

    var sql = new StringBuilder(SQL_INITIAL_CAPACITY);
    sql.append("select c.id, c.source_id, s.name as source_name, c.page_number, c.chunk_index,"
        + " c.content, 1 - (c.embedding OPERATOR(llm.<=>) ?) as similarity_score"
        + " from llm.notebook_source_chunks c join llm.notebook_sources s on s.id = c.source_id"
        + " where s.organization_id = ? and c.course_cohort_id = ? and c.learner_id = ?"
        + " and s.state = 'READY'"
        + " and (s.embedding_model = ? or ? is null)");

    if (allowedSources != null) {
      String placeholders = String.join(",", Collections.nCopies(allowedSources.size(), "?"));
      sql.append(" and c.source_id in (").append(placeholders).append(')');
      args.addAll(allowedSources);
    }
    sql.append(" order by c.embedding OPERATOR(llm.<=>) ? limit ?");
    args.add(vector);
    args.add(topK);

    return jdbc.query(sql.toString(), (rs, n) -> DocumentChunk.of(
        new DocumentChunk.Identity(
            rs.getObject("id", UUID.class),
            courseCohortId,
            rs.getObject("source_id", UUID.class)),
        new DocumentChunk.Location(
            rs.getString("source_name"),
            rs.getInt("page_number"),
            rs.getInt("chunk_index")),
        new DocumentChunk.Content(
            rs.getString("content"),
            rs.getDouble("similarity_score"))),
        args.toArray());
  }
}
