package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.notebook;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookIngestionQueuePort;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSource;
import ar.edu.utn.frc.tup.piv.llm.domain.notebook.NotebookSourceKind;
import com.pgvector.PGvector;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Cola de lectura de las fuentes propias (V271): {@code SKIP LOCKED}. */
@Repository
public class JdbcNotebookIngestionQueue implements NotebookIngestionQueuePort {
  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam plantilla JDBC del datasource propio */
  public JdbcNotebookIngestionQueue(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** {@inheritDoc} */
  @Override
  @Transactional
  public Optional<Claim> claimNext(Duration lease) {
    UUID token = UUID.randomUUID();
    // Lista para leer, o en lectura con el reclamo vencido (un worker que se cayó).
    var claimed = jdbc.query("update llm.notebook_sources set state = 'RUNNING', claim_token = ?,"
        + " claimed_until = now() + make_interval(secs => ?), attempts = attempts + 1,"
        + " updated_at = now() where id = (select id from llm.notebook_sources"
        + " where (state = 'QUEUED' and next_attempt_at <= now())"
        + " or (state = 'RUNNING' and claimed_until < now())"
        + " order by next_attempt_at, id for update skip locked limit 1)"
        + " returning " + JdbcNotebookSources.COLUMNS + ", attempts, organization_id, media_type",
        (rs, n) -> new Claim(JdbcNotebookSources.map(rs), token, rs.getInt("attempts"), null,
            rs.getObject("organization_id", UUID.class), rs.getString("media_type")),
        token, lease.toSeconds());
    if (claimed.isEmpty()) {
      return Optional.empty();
    }
    Claim claim = claimed.get(0);
    byte[] bytes = contentOf(claim.source());
    return Optional.of(new Claim(claim.source(), token, claim.attempts(), bytes,
        claim.organizationId(), claim.mediaType()));
  }

  /** {@inheritDoc} */
  @Override
  public Optional<UploadTrace> uploadTrace(UUID sourceId) {
    return jdbc.query("select request_id, traceparent from llm.notebook_sources where id = ?",
        (rs, n) -> new UploadTrace(rs.getString(1), rs.getString(2)), sourceId).stream().findFirst();
  }

  // Archivo: bytes en notebook_source_uploads; nota: texto en notebook_note_texts.
  private byte[] contentOf(NotebookSource source) {
    if (source.kind() == NotebookSourceKind.NOTE) {
      return jdbc.query("select body from llm.notebook_note_texts where source_id = ?",
          (rs, n) -> rs.getString(1).getBytes(StandardCharsets.UTF_8), source.id())
          .stream().findFirst().orElse(null);
    }
    return jdbc.query("select bytes from llm.notebook_source_uploads where source_id = ?",
        (rs, n) -> rs.getBytes(1), source.id()).stream().findFirst().orElse(null);
  }

  /** {@inheritDoc} */
  @Override
  @Transactional
  public boolean complete(UUID id, UUID token, List<ChunkRow> chunks, String model) {
    var owner = jdbc.query("select course_cohort_id, learner_id from llm.notebook_sources"
        + " where id = ? and claim_token = ? and state = 'RUNNING' for update",
        (rs, n) -> new UUID[] {rs.getObject(1, UUID.class), rs.getObject(2, UUID.class)}, id, token);
    if (owner.isEmpty()) {
      return false;
    }
    jdbc.batchUpdate("insert into llm.notebook_source_chunks (source_id, course_cohort_id,"
        + " learner_id, page_number, chunk_index, content, embedding) values (?, ?, ?, ?, ?, ?, ?)",
        chunks.stream().map(chunk -> new Object[] {id, owner.get(0)[0], owner.get(0)[1],
            chunk.pageNumber(), chunk.chunkIndex(), chunk.content(), new PGvector(chunk.vector())})
            .toList());
    jdbc.update("update llm.notebook_sources set state = 'READY', failure_code = null,"
        + " chunk_count = ?, embedding_model = ?, claim_token = null, claimed_until = null,"
        + " reindex_attempts = 0, updated_at = now() where id = ?", chunks.size(), model, id);
    jdbc.update("delete from llm.notebook_source_uploads where source_id = ?", id);
    return true;
  }

  /** {@inheritDoc} */
  @Override
  public boolean retryLater(UUID id, UUID token, Duration backoff) {
    return jdbc.update("update llm.notebook_sources set state = 'QUEUED', claim_token = null,"
        + " claimed_until = null, next_attempt_at = now() + make_interval(secs => ?),"
        + " updated_at = now() where id = ? and claim_token = ? and state = 'RUNNING'",
        backoff.toSeconds(), id, token) > 0;
  }

  /** {@inheritDoc} */
  @Override
  @Transactional
  public boolean fail(UUID id, UUID token, String code, boolean keepUpload) {
    boolean updated = jdbc.update("update llm.notebook_sources set state = 'FAILED',"
        + " failure_code = ?, claim_token = null, claimed_until = null, updated_at = now()"
        + " where id = ? and claim_token = ? and state = 'RUNNING'", code, id, token) > 0;
    if (updated && !keepUpload) {
      jdbc.update("delete from llm.notebook_source_uploads where source_id = ?", id);
    }
    return updated;
  }
}
