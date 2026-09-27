package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Persistencia JDBC directa de {@link RagDocument} (metadata de la fuente +
 * bytes del PDF), sin puerto — mismo estilo que {@link ConversationRepository}.
 * El motor de búsqueda vectorial de sus chunks es un puerto aparte ({@link
 * ar.edu.utn.frc.tup.piv.llm.domain.rag.VectorStorePort}) por ser un detalle de
 * infraestructura reemplazable; esta tabla no lo es. Portado de
 * `demoLLMSpringAi/.../rag/repository/RagDocumentRepository.java`. */
@Repository
public class RagDocumentRepository {
  /** Columnas comunes de metadata (sin los bytes del PDF) usadas por los SELECT
   * de esta clase. */
  private static final String COLUMNS =
      "id, course_cohort_id, file_name, file_size_bytes, page_count, chunk_count, uploaded_at,"
          + " preview_text, active";

  /** Acceso JDBC a la base propia del servicio. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam plantilla JDBC del datasource propio del servicio. */
  public RagDocumentRepository(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** Persiste un documento RAG junto con los bytes de su PDF.
   * @param document metadata del documento.
   * @param pdfBytes bytes del PDF original.
   * @return el mismo documento recibido. */
  public RagDocument save(RagDocument document, byte[] pdfBytes) {
    jdbc.update(
        "insert into llm.rag_documents (id, course_cohort_id, file_name, file_size_bytes,"
            + " page_count, chunk_count, uploaded_at, preview_text, pdf_bytes, active) values (?,"
            + " ?, ?, ?, ?, ?, ?, ?, ?, ?)",
        document.id(),
        document.courseCohortId(),
        document.fileName(),
        document.fileSizeBytes(),
        document.pageCount(),
        document.chunkCount(),
        document.uploadedAt(),
        document.previewText(),
        pdfBytes,
        document.active());
    return document;
  }

  /** Busca un documento RAG por id, sin sus bytes de PDF.
   * @param id documento a buscar.
   * @return el documento si existe. */
  public Optional<RagDocument> findById(UUID id) {
    return jdbc
        .query(
            "select " + COLUMNS + " from llm.rag_documents where id = ?",
            (rs, rowNum) -> mapRow(rs),
            id)
        .stream()
        .findFirst();
  }

  /** Lista los documentos activos (no retirados) de una cohorte.
   * @param courseCohortId cohorte a consultar.
   * @return los documentos activos de la cohorte, más recientes primero. */
  public List<RagDocument> findActiveByCourse(UUID courseCohortId) {
    return jdbc.query(
        "select "
            + COLUMNS
            + " from llm.rag_documents where course_cohort_id = ? and active = true order by"
            + " uploaded_at desc",
        (rs, rowNum) -> mapRow(rs),
        courseCohortId);
  }

  /** Obtiene los bytes del PDF de un documento.
   * @param id documento a consultar.
   * @return los bytes del PDF, o {@code null} si el documento no existe. */
  public byte[] getPdfBytes(UUID id) {
    return jdbc.query(
        "select pdf_bytes from llm.rag_documents where id = ?",
        rs -> rs.next() ? rs.getBytes("pdf_bytes") : null,
        id);
  }

  /** Retiro lógico: deja de usarse en búsquedas (el llamador filtra por
   * `active`) pero conserva la fila y sus chunks para auditoría — no se hace
   * `DELETE` (`docs/epicas/ep-09.md`).
   * @param id documento a retirar. */
  public void deactivate(UUID id) {
    jdbc.update("update llm.rag_documents set active = false where id = ?", id);
  }

  private static RagDocument mapRow(java.sql.ResultSet rs) throws java.sql.SQLException {
    return new RagDocument(
        new RagDocument.Identity(
            rs.getObject("id", UUID.class),
            rs.getObject("course_cohort_id", UUID.class),
            rs.getObject("uploaded_at", OffsetDateTime.class)),
        new RagDocument.Metadata(
            rs.getString("file_name"),
            rs.getLong("file_size_bytes"),
            rs.getInt("page_count"),
            rs.getInt("chunk_count"),
            rs.getString("preview_text")),
        new RagDocument.Lifecycle(rs.getBoolean("active")));
  }
}
