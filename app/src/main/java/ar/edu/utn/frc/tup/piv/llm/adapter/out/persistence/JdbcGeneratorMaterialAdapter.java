package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.GeneratorMaterialPort;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.MaterialDocument;
import ar.edu.utn.frc.tup.piv.llm.domain.generator.SourceFragment;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Material del generador leído de las tablas del RAG, solo lectura: no escribe
 * en {@code rag_documents} ni en {@code rag_chunks}. Respeta las mismas reglas
 * que el adaptador en memoria: documentos activos y de la cohorte, y nada de
 * fragmentos marcados como sospechosos de traer instrucciones.
 */
public final class JdbcGeneratorMaterialAdapter implements GeneratorMaterialPort {

  /** Documentos activos de una cohorte. */
  private static final String ACTIVE_DOCUMENTS_QUERY =
      "select d.id, d.file_name, d.page_count from llm.rag_documents d"
          + " where d.course_cohort_id = ? and d.active = true";
  /** Orden y tope del listado de documentos activos. */
  private static final String ACTIVE_DOCUMENTS_ORDER = " order by d.file_name, d.id limit ?";
  /** Documentos activos de una cohorte, por id, en orden estable. */
  private static final String ACTIVE_DOCUMENT_QUERY =
      "select d.id, d.file_name, d.page_count from llm.rag_documents d"
          + " where d.course_cohort_id = ? and d.id = any(?) and d.active = true";
  /** Orden estable de los documentos pedidos por id. */
  private static final String ACTIVE_DOCUMENT_ORDER = " order by d.file_name, d.id";
  /** Fragmentos utilizables de un documento activo dentro de un rango de páginas. */
  private static final String FRAGMENTS_QUERY =
      "select c.id, c.document_id, d.file_name, c.page_number, c.chunk_index, c.content"
          + " from llm.rag_chunks c join llm.rag_documents d on d.id = c.document_id"
          + " where d.course_cohort_id = ? and d.active = true and c.document_id = ?"
          + " and c.page_number between ? and ? and c.instruction_suspect = false";
  /** Orden de lectura de los fragmentos de un documento. */
  private static final String FRAGMENTS_ORDER = " order by c.page_number, c.chunk_index";
  /** Fragmentos que respaldan preguntas de conjuntos ya aprobados de la cohorte. */
  private static final String USED_FRAGMENTS_QUERY =
      "select distinct q.source_fragment_id from llm.generation_draft_questions q"
          + " join llm.generation_drafts d on d.id = q.draft_id"
          + " where q.course_cohort_id = ? and d.status = 'APPROVED'"
          + " and q.review_status = 'APPROVED' limit ?";

  /** Tope de documentos que lista una cohorte. */
  private static final int MAX_LISTED_DOCUMENTS = 500;

  /** Tope de fragmentos usados que se devuelven: solo orientan la preferencia. */
  private static final int MAX_USED_FRAGMENTS = 10_000;

  /** Acceso JDBC. */
  private final JdbcTemplate jdbc;

  /** Corte por ventana de disponibilidad de las secciones (SDD 18). */
  private final SectionAvailabilityFilter availability;

  /**
   * Crea el adaptador sin corte por ventana de disponibilidad.
   *
   * @param jdbcParam acceso JDBC
   */
  public JdbcGeneratorMaterialAdapter(JdbcTemplate jdbcParam) {
    this(jdbcParam, SectionAvailabilityFilter.disabled());
  }

  /**
   * Crea el adaptador.
   *
   * @param jdbcParam acceso JDBC
   * @param availabilityParam corte por ventana de disponibilidad
   */
  public JdbcGeneratorMaterialAdapter(
      JdbcTemplate jdbcParam, SectionAvailabilityFilter availabilityParam) {
    this.jdbc = jdbcParam;
    this.availability = availabilityParam;
  }

  @Override
  public List<MaterialDocument> activeDocuments(UUID courseCohortId) {
    return jdbc.query(
        ACTIVE_DOCUMENTS_QUERY + availability.andOpen() + ACTIVE_DOCUMENTS_ORDER,
        (rs, n) -> document(rs),
        courseCohortId,
        MAX_LISTED_DOCUMENTS);
  }

  @Override
  public List<MaterialDocument> activeDocuments(UUID courseCohortId, Collection<UUID> documentIds) {
    if (documentIds.isEmpty()) {
      return List.of();
    }
    UUID[] ids = new HashSet<>(documentIds).toArray(UUID[]::new);
    return jdbc.query(
        ACTIVE_DOCUMENT_QUERY + availability.andOpen() + ACTIVE_DOCUMENT_ORDER,
        statement -> {
          statement.setObject(1, courseCohortId);
          statement.setArray(2, statement.getConnection().createArrayOf("uuid", ids));
        },
        (rs, n) -> document(rs));
  }

  @Override
  public List<SourceFragment> fragments(
      UUID courseCohortId, UUID documentId, int pageFrom, int pageTo) {
    return jdbc.query(
        FRAGMENTS_QUERY + availability.andOpen() + FRAGMENTS_ORDER,
        (rs, n) ->
            new SourceFragment(
                rs.getObject("id", UUID.class),
                rs.getObject("document_id", UUID.class),
                rs.getString("file_name"),
                rs.getInt("page_number"),
                rs.getInt("chunk_index"),
                rs.getString("content")),
        courseCohortId,
        documentId,
        pageFrom,
        pageTo);
  }

  @Override
  public Set<UUID> usedFragmentIds(UUID courseCohortId) {
    return Set.copyOf(
        jdbc.query(
            USED_FRAGMENTS_QUERY,
            (rs, n) -> rs.getObject(1, UUID.class),
            courseCohortId,
            MAX_USED_FRAGMENTS));
  }

  private static MaterialDocument document(java.sql.ResultSet rs) throws java.sql.SQLException {
    return new MaterialDocument(
        rs.getObject("id", UUID.class), rs.getString("file_name"), rs.getInt("page_count"));
  }
}
