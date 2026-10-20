package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagReindexStore;
import com.pgvector.PGvector;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** {@link RagReindexStore} sobre {@code rag_chunks} con la misma cola interna
 * {@code FOR UPDATE SKIP LOCKED} que usan los demás workers del servicio. */
@Repository
public class JdbcRagReindexStore implements RagReindexStore {
  /** Fragmentos de documentos activos sin vector o con el de otro modelo. Los de
   * texto vacío se excluyen: ningún modelo los vectoriza, y si entraran a la
   * cola se tomarían primero en cada ciclo y trabarían el reindexado. */
  private static final String NEEDS_REINDEX =
      " from llm.rag_chunks c join llm.rag_documents d on d.id = c.document_id and d.active"
          + " where " + PgVectorStoreAdapter.ACTIVE_EMBEDDING_MODEL + " is not null"
          + " and btrim(c.content) <> ''"
          + " and (c.embedding is null or c.embedding_model is distinct from "
          + PgVectorStoreAdapter.ACTIVE_EMBEDDING_MODEL + ")";

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam plantilla JDBC del datasource propio del servicio. */
  public JdbcRagReindexStore(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** {@inheritDoc}. */
  @Override
  public List<PendingChunk> claimBatch(int limit) {
    return claimBatch(limit, Collections.emptySet());
  }

  /** {@inheritDoc}. */
  @Override
  public List<PendingChunk> claimBatch(int limitParam, Set<UUID> excludedCohorts) {
    if (excludedCohorts == null || excludedCohorts.isEmpty()) {
      return jdbc.query(
          "select c.id, c.content, d.course_cohort_id" + NEEDS_REINDEX
              + " order by c.id limit ? for update of c skip locked",
          (rs, row) -> new PendingChunk(
              rs.getObject("id", UUID.class), rs.getString("content"),
              rs.getObject("course_cohort_id", UUID.class)),
          limitParam);
    }
    // Exclusión de cohortes sin IA: no se reclaman chunks de esas cohortes.
    String placeholders = String.join(",", Collections.nCopies(excludedCohorts.size(), "?"));
    Object[] args = new Object[excludedCohorts.size() + 1];
    int idx = 0;
    for (UUID cohortId : excludedCohorts) {
      args[idx++] = cohortId;
    }
    args[idx] = limitParam;
    return jdbc.query(
        "select c.id, c.content, d.course_cohort_id" + NEEDS_REINDEX
            + " and not (d.course_cohort_id = any(array[" + placeholders + "]::uuid[]))"
            + " order by c.id limit ? for update of c skip locked",
        (rs, row) -> new PendingChunk(
            rs.getObject("id", UUID.class), rs.getString("content"),
            rs.getObject("course_cohort_id", UUID.class)),
        args);
  }

  /** {@inheritDoc}. */
  @Override
  public void update(List<EmbeddedChunk> embedded) {
    jdbc.batchUpdate(
        "update llm.rag_chunks set embedding = ?, embedding_model = ? where id = ?",
        embedded.stream()
            .map(chunk -> new Object[] {
              new PGvector(chunk.vector()), chunk.embeddingModel(), chunk.id()})
            .toList());
  }

  /** {@inheritDoc}. */
  @Override
  public Map<UUID, Integer> pendingByDocument(Collection<UUID> documentIds) {
    if (documentIds == null || documentIds.isEmpty()) {
      return Map.of();
    }
    String in = String.join(",", Collections.nCopies(documentIds.size(), "?"));
    Map<UUID, Integer> pending = new HashMap<>();
    jdbc.query(
        "select c.document_id, count(*) as pending" + NEEDS_REINDEX
            + " and c.document_id in (" + in + ") group by c.document_id",
        rs -> {
          pending.put(rs.getObject("document_id", UUID.class), rs.getInt("pending"));
        },
        documentIds.toArray());
    return pending;
  }
}
