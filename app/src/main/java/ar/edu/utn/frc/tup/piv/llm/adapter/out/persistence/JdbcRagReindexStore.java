package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagReindexStore;
import com.pgvector.PGvector;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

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
  @Transactional
  public List<PendingChunk> claimBatch(int limitParam, Set<UUID> excludedCohorts) {
    List<Object> args = new ArrayList<>();
    String exclusion = "";
    if (excludedCohorts != null && !excludedCohorts.isEmpty()) {
      String placeholders = String.join(",", Collections.nCopies(excludedCohorts.size(), "?"));
      exclusion = " and not (d.course_cohort_id = any(array[" + placeholders + "]::uuid[]))";
      args.addAll(excludedCohorts);
    }
    args.add(limitParam);
    return jdbc.query(
        "with due as (select c.id, d.course_cohort_id, " + PgVectorStoreAdapter.ACTIVE_EMBEDDING_MODEL
            + " as expected_model" + NEEDS_REINDEX
            + " and (c.reindex_claim_until is null or c.reindex_claim_until <= clock_timestamp())" + exclusion
            + " order by c.id limit ? for update of c skip locked)"
            + " update llm.rag_chunks c set reindex_claim_token = gen_random_uuid(),"
            + " reindex_claim_until = clock_timestamp() + interval '60 seconds' from due where c.id = due.id"
            + " returning c.id, c.content, due.course_cohort_id, c.reindex_claim_token, due.expected_model",
        (rs, row) -> new PendingChunk(
            rs.getObject("id", UUID.class), rs.getString("content"),
            rs.getObject("course_cohort_id", UUID.class), rs.getObject("reindex_claim_token", UUID.class),
            rs.getString("expected_model")),
        args.toArray());
  }

  /** {@inheritDoc}. */
  @Override
  @Transactional
  public int update(List<EmbeddedChunk> embedded) {
    int updated = 0;
    for (EmbeddedChunk chunk : embedded) {
      updated += jdbc.update(
          "update llm.rag_chunks c set embedding = ?, embedding_model = ?,"
              + " reindex_claim_token = null, reindex_claim_until = null from llm.rag_documents d"
              + " where c.document_id = d.id and d.active and c.id = ? and c.content = ?"
              + " and c.reindex_claim_token = ? and c.reindex_claim_until > clock_timestamp()"
              + " and " + PgVectorStoreAdapter.ACTIVE_EMBEDDING_MODEL + " = ? and ? = ?",
          updateArguments(chunk));
    }
    return updated;
  }

  private static Object[] updateArguments(EmbeddedChunk chunk) {
    PendingChunk claim = chunk.claim();
    if (claim == null || claim.claimToken() == null || !chunk.id().equals(claim.id())) {
      throw new IllegalArgumentException("El cierre de reindexado requiere su claim persistido");
    }
    return new Object[] {new PGvector(chunk.vector()), chunk.embeddingModel(), chunk.id(), claim.content(),
        claim.claimToken(), claim.expectedModel(), chunk.embeddingModel(), claim.expectedModel()};
  }

  /** {@inheritDoc}. */
  @Override
  @Transactional
  public boolean renew(List<PendingChunk> chunks, Duration lease) {
    int renewed = 0;
    for (PendingChunk chunk : chunks) {
      renewed += jdbc.update(
          "update llm.rag_chunks c set reindex_claim_until = clock_timestamp() + (? * interval '1 millisecond')"
              + " from llm.rag_documents d where c.document_id = d.id and d.active"
              + " and c.id = ? and c.reindex_claim_token = ? and c.reindex_claim_until > clock_timestamp()"
              + " and c.content = ? and " + PgVectorStoreAdapter.ACTIVE_EMBEDDING_MODEL + " = ?",
          lease.toMillis(), chunk.id(), chunk.claimToken(), chunk.content(), chunk.expectedModel());
    }
    return renewed == chunks.size();
  }

  /** {@inheritDoc}. */
  @Override
  public void release(List<PendingChunk> chunks) {
    jdbc.batchUpdate(
        "update llm.rag_chunks set reindex_claim_token = null, reindex_claim_until = null"
            + " where id = ? and reindex_claim_token = ?",
        chunks.stream().map(chunk -> new Object[] {chunk.id(), chunk.claimToken()}).toList());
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

  /** {@inheritDoc}. */
  @Override
  public IndexSize indexSize(UUID courseCohortId) {
    Long chunks = jdbc.queryForObject(
        "select count(*) from llm.rag_chunks c join llm.rag_documents d on d.id = c.document_id and d.active"
            + " where d.course_cohort_id = ? and btrim(c.content) <> ''",
        Long.class, courseCohortId);
    List<String> model = jdbc.queryForList(
        "select " + PgVectorStoreAdapter.ACTIVE_EMBEDDING_MODEL + " from (select ?::uuid as course_cohort_id) d",
        String.class, courseCohortId);
    return new IndexSize(chunks == null ? 0L : chunks, model.isEmpty() ? null : model.get(0));
  }
}
