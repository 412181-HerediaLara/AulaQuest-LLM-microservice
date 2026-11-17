package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookNotePort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NoteFormat;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookNote;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSource;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Notas propias del cuaderno en PostgreSQL (V273). El texto vive en
 * {@code notebook_note_texts}, que hereda el dueño de {@code notebook_sources}:
 * toda lectura pasa por el filtro de organización, curso y alumno de la fuente. */
@Repository
public class JdbcNotebookNotes implements NotebookNotePort {
  /** Filtro del dueño: organización, curso y alumno. */
  private static final String OWNER = " where organization_id = ? and course_cohort_id = ?"
      + " and learner_id = ?";

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;
  /** Organización del pedido. */
  private final OrganizationScopeContext organizations;

  /** @param jdbcParam plantilla JDBC del datasource propio
   * @param organizationsParam organización del pedido */
  public JdbcNotebookNotes(JdbcTemplate jdbcParam, OrganizationScopeContext organizationsParam) {
    this.jdbc = jdbcParam;
    this.organizations = organizationsParam;
  }

  /** {@inheritDoc} */
  @Override
  @Transactional
  public NotebookSource insert(NewNote note) {
    NotebookSource saved = jdbc.queryForObject("insert into llm.notebook_sources (organization_id,"
        + " course_cohort_id, learner_id, kind, name, media_type, size_bytes, content_hash,"
        + " request_id, traceparent) values (?, ?, ?, 'NOTE', ?, ?, ?, ?, ?, ?)"
        + " returning " + JdbcNotebookSources.COLUMNS, (rs, n) -> JdbcNotebookSources.map(rs),
        organizations.organizationForWrite(), note.courseCohortId(), note.learnerId(), note.name(),
        note.format().mediaType(), (long) note.body().getBytes(StandardCharsets.UTF_8).length,
        note.hash(), note.trace().requestId(), note.trace().traceparent());
    jdbc.update("insert into llm.notebook_note_texts (source_id, format, body) values (?, ?, ?)",
        saved.id(), note.format().name(), note.body());
    return saved;
  }

  /** {@inheritDoc} */
  @Override
  public Optional<NotebookSource> findGenerated(UUID courseCohortId, UUID learnerId, UUID messageId) {
    return jdbc.query("select " + JdbcNotebookSources.COLUMNS + " from llm.notebook_sources" + OWNER
        + " and generated_from_message_id = ?", (rs, n) -> JdbcNotebookSources.map(rs),
        organizations.organizationFilter(), courseCohortId, learnerId, messageId).stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public void lockSummary(UUID messageId) {
    jdbc.queryForList("select pg_advisory_xact_lock(hashtextextended(?, 0))", messageId.toString());
  }

  /** {@inheritDoc} */
  @Override
  public void markGenerated(UUID sourceId, UUID messageId) {
    jdbc.update("update llm.notebook_sources set generated_from_message_id = ?"
        + " where id = ? and generated_from_message_id is null", messageId, sourceId);
  }

  /** {@inheritDoc} */
  @Override
  public Optional<NotebookNote> find(UUID id, UUID courseCohortId, UUID learnerId) {
    List<NotebookNote> found = jdbc.query("select " + JdbcNotebookSources.COLUMNS + ", format, body"
        + " from llm.notebook_sources join llm.notebook_note_texts on source_id = id" + OWNER
        + " and id = ? and kind = 'NOTE'",
        (rs, n) -> new NotebookNote(JdbcNotebookSources.map(rs), NoteFormat.valueOf(rs.getString("format")),
            rs.getString("body")),
        organizations.organizationFilter(), courseCohortId, learnerId, id);
    return found.stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  @Transactional
  public boolean update(UUID id, UUID courseCohortId, UUID learnerId, Edit edit) {
    // La fila bloqueada serializa la edición con el worker y con otra edición.
    List<Integer> locked = jdbc.query("select 1 from llm.notebook_sources" + OWNER
        + " and id = ? and kind = 'NOTE' for update", (rs, n) -> rs.getInt(1),
        organizations.organizationFilter(), courseCohortId, learnerId, id);
    if (locked.isEmpty()) {
      return false;
    }
    // Sin reclamo, el complete del worker que leía la versión vieja no la encuentra.
    jdbc.update("update llm.notebook_sources set name = ?, content_hash = ?, media_type = ?,"
        + " size_bytes = ?, state = 'QUEUED', failure_code = null, attempts = 0,"
        + " next_attempt_at = now(), claim_token = null, claimed_until = null, chunk_count = 0,"
        + " embedding_model = null, reindex_attempts = 0, updated_at = now() where id = ?",
        edit.name(), edit.hash(), edit.format().mediaType(),
        (long) edit.body().getBytes(StandardCharsets.UTF_8).length, id);
    jdbc.update("delete from llm.notebook_source_chunks where source_id = ?", id);
    jdbc.update("update llm.notebook_note_texts set format = ?, body = ?, updated_at = now()"
        + " where source_id = ?", edit.format().name(), edit.body(), id);
    return true;
  }
}
