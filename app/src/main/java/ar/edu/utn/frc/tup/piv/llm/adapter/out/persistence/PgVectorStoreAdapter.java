package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.EmbeddingResult;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.DocumentChunkPage;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.VectorStorePort;
import com.pgvector.PGvector;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Adaptador pgvector de {@link VectorStorePort}, portado de
 * `demoLLMSpringAi/.../rag/service/PgVectorStoreService.java` — sin el fallback
 * automático a memoria (TF-IDF) que tenía la demo: la infraestructura de
 * `llm-service` siempre tiene PostgreSQL+pgvector (regla de plataforma), así
 * que ese fallback no es una rama de producción acá (decisión documentada en
 * `docs/estado-implementacion/ep-09/`). */
@Repository
public class PgVectorStoreAdapter implements VectorStorePort {
  /** Modelo de embeddings activo, {@code "proveedor:modelo"}, del curso del
   * documento {@code d}: primero el de la key personal que un docente activó
   * para los embeddings del curso (activarla o desactivarla cambia el modelo
   * y dispara el reindexado), después el que el curso reemplazó (ADR-027) o
   * el de la organización de ese curso (#3949): solo esos vectores son
   * comparables con el de la consulta. */
  public static final String ACTIVE_EMBEDDING_MODEL =
      "coalesce((select dep.provider_key || ':' || dep.model_id from llm.personal_key_course_activation pk"
          + " join llm.model_deployments dep on dep.id = pk.model_deployment_id"
          + " where pk.course_cohort_id = d.course_cohort_id and pk.function = 'embedding' and pk.enabled),"
          + " (select dep.provider_key || ':' || dep.model_id from llm.course_function_model_config cf"
          + " join llm.model_deployments dep on dep.id = cf.model_deployment_id"
          + " where cf.course_cohort_id = d.course_cohort_id and cf.function = 'embedding' and cf.enabled"
          + " and cf.activation_state = 'ACTIVE'),"
          + " (select dep.provider_key || ':' || dep.model_id from llm.function_model_config f"
          + " join llm.model_deployments dep on dep.id = f.model_deployment_id"
          + " join llm.course_organizations co on co.organization_id = f.organization_id"
          + " where co.course_id = d.course_cohort_id and f.function = 'embedding' and f.enabled))";

  /** Factor multiplicador para el pool de candidatos más cercanos antes de
   * deduplicar. */
  private static final int CANDIDATE_POOL_FACTOR = 2;

  /** Margen aditivo mínimo para el pool de candidatos más cercanos. */
  private static final int CANDIDATE_POOL_MARGIN = 10;

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** Diagnóstico de una búsqueda vacía por modelo de embeddings (T6). */
  private final RagEmbeddingDiagnostics diagnostics;

  /** Corte por ventana de disponibilidad de las secciones (SDD 18). */
  private final SectionAvailabilityFilter availability;

  /** Crea el almacén vectorial con corte por ventana de disponibilidad.
   * @param jdbcParam plantilla JDBC del datasource propio del servicio
   * @param diagnosticsParam diagnóstico de búsquedas vacías
   * @param availabilityParam corte por ventana de disponibilidad */
  public PgVectorStoreAdapter(
      JdbcTemplate jdbcParam,
      RagEmbeddingDiagnostics diagnosticsParam,
      SectionAvailabilityFilter availabilityParam) {
    this.jdbc = jdbcParam;
    this.diagnostics = diagnosticsParam;
    this.availability = availabilityParam;
  }

  /** Reemplaza todos los fragmentos indexados de un documento por los dados
   * sus embeddings.
   * @param documentId documento cuyos fragmentos se reemplazan.
   * @param chunks fragmentos a indexar.
   * @param embeddings embeddings por fragmento (por posición), o
   *     {@code null} */
  @Override
  public void indexChunks(
      UUID documentId, List<DocumentChunk> chunks, List<EmbeddingResult> embeddings) {
    indexChunks(documentId, chunks, embeddings, Set.of());
  }

  /** Reemplaza los fragmentos de un documento guardando la marca de patrones
   * de instrucción (#3960).
   * @param documentId documento cuyos fragmentos se reemplazan.
   * @param chunks fragmentos a indexar.
   * @param embeddings embeddings por fragmento (por posición), o {@code null}
   * @param instructionSuspectIds ids de los fragmentos marcados */
  @Override
  public void indexChunks(
      UUID documentId,
      List<DocumentChunk> chunks,
      List<EmbeddingResult> embeddings,
      Set<UUID> instructionSuspectIds) {
    jdbc.update("delete from llm.rag_chunks where document_id = ?", documentId);

    List<Object[]> batchArgs = new ArrayList<>(chunks.size());
    for (int i = 0; i < chunks.size(); i++) {
      DocumentChunk chunk = chunks.get(i);
      EmbeddingResult embedding =
          (embeddings != null && i < embeddings.size()) ? embeddings.get(i) : null;
      batchArgs.add(
          new Object[] {
            chunk.id(),
            chunk.documentId(),
            chunk.documentName(),
            chunk.pageNumber(),
            chunk.chunkIndex(),
            chunk.contentText(),
            toPgVector(embedding),
            instructionSuspectIds.contains(chunk.id()),
            modelKey(embedding),
            pageTypeOrNull(chunk.pageType()),
            chunk.imageRef(),
            chunk.sectionTitle(),
            chunk.sourcePath(),
            chunk.sourceRevision()
          });
    }
    jdbc.batchUpdate(
        "insert into llm.rag_chunks (id, document_id, document_name, page_number, chunk_index,"
            + " content, embedding, instruction_suspect, embedding_model, page_type, image_ref,"
            + " section_title, source_path, source_revision)"
            + " values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
        batchArgs);
  }

  /** Indexa un único fragmento con su embedding.
   * @param chunk fragmento a indexar.
   * @param embedding embedding del fragmento, o {@code null}. */
  @Override
  public void addChunk(DocumentChunk chunk, EmbeddingResult embedding) {
    jdbc.update(
        "insert into llm.rag_chunks (id, document_id, document_name, page_number, chunk_index,"
            + " content, embedding, embedding_model, page_type, image_ref, section_title,"
            + " source_path, source_revision) values"
            + " (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
        chunk.id(),
        chunk.documentId(),
        chunk.documentName(),
        chunk.pageNumber(),
        chunk.chunkIndex(),
        chunk.contentText(),
        toPgVector(embedding),
        modelKey(embedding),
        pageTypeOrNull(chunk.pageType()),
        chunk.imageRef(),
        chunk.sectionTitle(),
        chunk.sourcePath(),
        chunk.sourceRevision());
  }

  /** Normaliza el tipo de página del fragmento: una cadena vacía se persiste
   * como SQL {@code NULL} (auditoría EP-09, T09), nunca como {@code ''}.
   * @param pageType tipo de página del fragmento, o {@code null}
   * @return el tipo recortado, o {@code null} si viene ausente o en blanco */
  private static String pageTypeOrNull(String pageType) {
    return pageType == null || pageType.isBlank() ? null : pageType.trim();
  }

  /** Busca los fragmentos más similares al vector de consulta, restringidos.
   * @param courseCohortId cohorte a la que deben pertenecer los documentos.
   * @param documentIds documentos a los que restringir la búsqueda.
   * @param queryVector vector de la consulta.
   * @param topK cantidad máxima de fragmentos a devolver.
   * @return los fragmentos más similares, ordenados por similitud */
  @Override
  public List<DocumentChunk> searchTopK(
      UUID courseCohortId, List<UUID> documentIds, float[] queryVector, int topK) {
    return search(courseCohortId, documentIds, queryVector, topK, false);
  }

  /** Excluye los marcados (#3960) en la consulta, antes del LIMIT.
   * @param courseCohortId cohorte a la que deben pertenecer los documentos.
   * @param documentIds documentos a los que restringir la búsqueda.
   * @param queryVector vector de la consulta.
   * @param topK cantidad máxima de fragmentos a devolver.
   * @return los fragmentos más similares, ordenados por similitud */
  @Override
  public List<DocumentChunk> searchTopKExcludingSuspects(
      UUID courseCohortId, List<UUID> documentIds, float[] queryVector, int topK) {
    return search(courseCohortId, documentIds, queryVector, topK, true);
  }

  private List<DocumentChunk> search(
      UUID courseCohortId,
      List<UUID> documentIds,
      float[] queryVector,
      int topK,
      boolean excludeInstructionSuspect) {
    if (courseCohortId == null
        || documentIds == null
        || documentIds.isEmpty()
        || queryVector == null
        || topK <= 0) {
      return Collections.emptyList();
    }

    PGvector pgQueryVector = new PGvector(queryVector);
    String inSql = String.join(",", Collections.nCopies(documentIds.size(), "?"));
    // El operador <=> queda en el esquema `llm` (la extensión se crea allí),
    // fuera del search_path por defecto.
    // El CTE MATERIALIZED acota primero el universo autorizado (cohorte,
    // documentos pedidos, activos, modelo de embeddings y sospechosos).
    // nearest recupera primero los N candidatos más cercanos con el LIMIT
    // indexado, evitando calcular distancias y md5 sobre todo el corpus.
    // deduped aplica DISTINCT ON solo sobre esos N candidatos cercanos.
    // El orden final queda estrictamente por similitud; el desempate por
    // estructura/prosa se delega al dominio (RagReranker / SupportPolicy).
    int candidatePool = Math.max(topK * CANDIDATE_POOL_FACTOR, topK + CANDIDATE_POOL_MARGIN);
    String sql =
        "with scoped as materialized (select c.id, d.course_cohort_id, c.document_id,"
            + " c.document_name, c.page_number, c.chunk_index, c.content, c.section_title,"
            + " c.page_type, c.image_ref, c.source_path, c.source_revision, c.embedding from llm.rag_chunks c join"
            + " llm.rag_documents d on d.id = c.document_id and d.active = true and"
            + " d.course_cohort_id = ? where c.document_id in ("
            + inSql
            + ") and c.embedding is not null" + availability.andOpen() + " "
            + (excludeInstructionSuspect ? "and c.instruction_suspect = false " : "")
            + "and (" + ACTIVE_EMBEDDING_MODEL + " is null or c.embedding_model = "
            + ACTIVE_EMBEDDING_MODEL + ")) "
            + ", nearest as (select id, course_cohort_id, document_id, document_name, page_number,"
            + " chunk_index, content, section_title, page_type, image_ref, source_path,"
            + " source_revision, (1 - (embedding OPERATOR(llm.<=>) ?)) as similarity from scoped"
            + " order by embedding OPERATOR(llm.<=>) ? limit ?) "
            + ", deduped as (select distinct on (document_id, page_number, md5(content))"
            + " id, course_cohort_id, document_id, document_name, page_number, chunk_index,"
            + " content, section_title, page_type, image_ref, source_path, source_revision,"
            + " similarity from nearest"
            + " order by document_id, page_number, md5(content), similarity desc, chunk_index asc, id asc) "
            + "select id, course_cohort_id, document_id, document_name, page_number,"
            + " chunk_index, content, section_title, page_type, image_ref, source_path,"
            + " source_revision, similarity from deduped"
            + " order by similarity desc, chunk_index asc, id asc limit ?";

    List<Object> params = new ArrayList<>();
    params.add(courseCohortId);
    params.addAll(documentIds);
    params.add(pgQueryVector);
    params.add(pgQueryVector);
    params.add(candidatePool);
    params.add(topK);

    List<DocumentChunk> results = jdbc.query(
        sql,
        (rs, row) ->
            DocumentChunk.of(
                new DocumentChunk.Identity(
                    rs.getObject("id", UUID.class), rs.getObject("course_cohort_id", UUID.class), rs.getObject("document_id", UUID.class)),
                new DocumentChunk.Location(
                    rs.getString("document_name"),
                    rs.getInt("page_number"),
                    rs.getInt("chunk_index"),
                    rs.getString("section_title"),
                    rs.getString("source_path"),
                    rs.getString("source_revision")),
                new DocumentChunk.Content(
                    rs.getString("content"),
                    rs.getDouble("similarity"),
                    rs.getString("page_type"),
                    rs.getString("image_ref"))),
        params.toArray());
    if (results.isEmpty()) {
      diagnostics.warnIfNoActiveVectors(courseCohortId, documentIds);
    }
    return results;
  }

  /** Lista los fragmentos de un documento de forma paginada.
   * @param documentId documento a consultar.
   * @param page número de página (base 0).
   * @param size tamaño de página.
   * @return fragmentos paginados del documento. */
  @Override
  public DocumentChunkPage getChunks(UUID documentId, int page, int size) {
    Long total = jdbc.queryForObject(
        "select count(*) from llm.rag_chunks where document_id = ?",
        Long.class,
        documentId);
    long totalElements = total != null ? total : 0L;
    if (totalElements == 0 || size <= 0 || page < 0 || (long) page * size >= totalElements) {
      return DocumentChunkPage.of(List.of(), page, size, totalElements);
    }
    int offset = page * size;
    List<DocumentChunk> chunks = jdbc.query(
        "select c.id, d.course_cohort_id, c.document_id, c.document_name, c.page_number,"
            + " c.chunk_index, c.content, c.section_title, c.page_type, c.image_ref,"
            + " c.source_path, c.source_revision from"
            + " llm.rag_chunks c join llm.rag_documents d on d.id = c.document_id"
            + " where c.document_id = ? order by c.chunk_index asc, c.id asc limit ? offset ?",
        (rs, row) -> mapChunk(rs),
        documentId, size, offset);
    return DocumentChunkPage.of(chunks, page, size, totalElements);
  }

  /** Lista los fragmentos de un documento, en orden.
   * @param documentId documento a consultar.
   * @return los fragmentos del documento. */
  @Override
  public List<DocumentChunk> getChunks(UUID documentId) {
    return jdbc.query(
        "select c.id, d.course_cohort_id, c.document_id, c.document_name, c.page_number,"
            + " c.chunk_index, c.content, c.section_title, c.page_type, c.image_ref,"
            + " c.source_path, c.source_revision from"
            + " llm.rag_chunks c join llm.rag_documents d on d.id = c.document_id where c.document_id = ? order by c.chunk_index asc",
        (rs, row) -> mapChunk(rs),
        documentId);
  }

  private static DocumentChunk mapChunk(ResultSet rs) throws SQLException {
    return DocumentChunk.of(
        new DocumentChunk.Identity(
            rs.getObject("id", UUID.class),
            rs.getObject("course_cohort_id", UUID.class),
            rs.getObject("document_id", UUID.class)),
        new DocumentChunk.Location(
            rs.getString("document_name"),
            rs.getInt("page_number"),
            rs.getInt("chunk_index"),
            rs.getString("section_title"),
            rs.getString("source_path"),
            rs.getString("source_revision")),
        new DocumentChunk.Content(
            rs.getString("content"),
            0.0,
            rs.getString("page_type"),
            rs.getString("image_ref")));
  }

  /** Elimina todos los fragmentos indexados de un documento.
   * @param documentId documento cuyos fragmentos se eliminan. */
  @Override
  public void deleteChunks(UUID documentId) {
    jdbc.update("delete from llm.rag_chunks where document_id = ?", documentId);
  }

  /** @param embedding resultado cuyo modelo se guarda junto al vector
   * @return el modelo que generó el vector, o {@code null} si el fragmento
   *     quedó sin vector (pendiente de embedding) */
  private static String modelKey(EmbeddingResult embedding) {
    return embedding != null && embedding.vector() != null && embedding.vector().length > 0
        ? embedding.modelKey()
        : null;
  }

  /** Un vector nulo o vacío (texto que no se pudo vectorizar, tolerado por
   * {@code EmbeddingInvocationService.embedBatch}) se guarda como {@code NULL}:
   * pgvector rechaza un vector de 0 dimensiones y abortaría el lote entero.
   * @param embedding resultado cuyo vector se traduce a {@code embedding}.
   * @return el vector de pgvector, o {@code null} si no tiene dimensiones. */
  private PGvector toPgVector(EmbeddingResult embedding) {
    return (embedding != null && embedding.vector() != null && embedding.vector().length > 0)
        ? new PGvector(embedding.vector())
        : null;
  }
}
