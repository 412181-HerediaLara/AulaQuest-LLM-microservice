package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.notebook;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.PgVectorStoreAdapter;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.NotebookReindexPort;
import com.pgvector.PGvector;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.function.IntFunction;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** {@link NotebookReindexPort} sobre las fuentes propias (V271). */
@Repository
public class JdbcNotebookReindex implements NotebookReindexPort {
  /** Fuente lista con vector de otro modelo que el activo; d es la fuente. */
  private static final String STALE = " from llm.notebook_sources d where d.state = 'READY'"
      + " and d.embedding_model is distinct from " + PgVectorStoreAdapter.ACTIVE_EMBEDDING_MODEL
      + " and " + PgVectorStoreAdapter.ACTIVE_EMBEDDING_MODEL + " is not null"
      + " and (d.claim_token is null or d.claimed_until < now())";

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam plantilla JDBC del datasource propio */
  public JdbcNotebookReindex(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** {@inheritDoc} */
  @Override
  @Transactional
  public Optional<Stale> claimStale(Duration lease) {
    UUID token = UUID.randomUUID();
    var claimed = jdbc.query("update llm.notebook_sources s set claim_token = ?,"
        + " claimed_until = now() + make_interval(secs => ?) where s.id = (select d.id" + STALE
        + " order by d.id for update of d skip locked limit 1)"
        + " returning s.id, s.course_cohort_id, s.organization_id",
        (rs, n) -> new UUID[] {rs.getObject("id", UUID.class), rs.getObject("course_cohort_id", UUID.class),
            rs.getObject("organization_id", UUID.class)}, token, lease.toSeconds());
    if (claimed.isEmpty()) {
      return Optional.empty();
    }
    UUID[] row = claimed.get(0);
    List<String> contents = jdbc.queryForList("select content from llm.notebook_source_chunks"
        + " where source_id = ? order by chunk_index", String.class, row[0]);
    return Optional.of(new Stale(row[0], token, row[1], row[2], contents));
  }

  /** {@inheritDoc} */
  @Override
  @Transactional
  public boolean replaceVectors(UUID sourceId, UUID token, List<float[]> vectors, String model) {
    var owned = jdbc.queryForList("select id from llm.notebook_sources where id = ? and claim_token = ?"
        + " and state = 'READY' for update", UUID.class, sourceId, token);
    if (owned.isEmpty()) {
      return false;
    }
    List<UUID> chunks = jdbc.queryForList("select id from llm.notebook_source_chunks where source_id = ?"
        + " order by chunk_index", UUID.class, sourceId);
    if (chunks.size() != vectors.size()) {
      // No es que cambió: es un lote roto, y el worker lo cuenta como fallo.
      throw new IllegalStateException("La fuente no tiene un fragmento por vector");
    }
    jdbc.batchUpdate("update llm.notebook_source_chunks set embedding = ? where id = ?",
        java.util.stream.IntStream.range(0, chunks.size())
            .mapToObj(i -> new Object[] {new PGvector(vectors.get(i)), chunks.get(i)}).toList());
    jdbc.update("update llm.notebook_sources set embedding_model = ?, claim_token = null,"
        + " claimed_until = null, reindex_attempts = 0, updated_at = now() where id = ?", model, sourceId);
    return true;
  }

  /** {@inheritDoc} */
  @Override
  @Transactional
  public OptionalInt postponeAfterFailure(UUID sourceId, UUID token, IntFunction<Duration> waitAfter) {
    var counted = jdbc.queryForList("update llm.notebook_sources set reindex_attempts = reindex_attempts + 1"
        + " where id = ? and claim_token = ? returning reindex_attempts", Integer.class, sourceId, token);
    if (counted.isEmpty()) {
      return OptionalInt.empty();
    }
    int attempt = counted.get(0);
    jdbc.update("update llm.notebook_sources set claimed_until = now() + make_interval(secs => ?)"
        + " where id = ?", waitAfter.apply(attempt).toSeconds(), sourceId);
    return OptionalInt.of(attempt);
  }
}
