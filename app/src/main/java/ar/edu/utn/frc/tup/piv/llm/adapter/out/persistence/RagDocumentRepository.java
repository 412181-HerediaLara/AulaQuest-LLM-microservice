package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialAlreadyIndexedException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.MaterialPlacement;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocument;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagActiveDocumentQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagDocumentRetirementPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagDocumentIngestionPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagChatDocumentQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagBenchmarkDocumentQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagMaterialDocumentPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagUnitOrderQueryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagVersionActivationPort;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocumentActivationException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocumentNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagIngestionJob;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Persistencia JDBC directa de {@link RagDocument} (metadata de la fuente +
 * bytes del PDF), sin puerto — mismo estilo que {@link ConversationRepository}.
 * El motor de búsqueda vectorial de sus chunks es un puerto aparte ({@link
 * ar.edu.utn.frc.tup.piv.llm.domain.rag.VectorStorePort}) por ser un detalle de
 * infraestructura reemplazable; esta tabla no lo es. Portado de
 * `demoLLMSpringAi/.../rag/repository/RagDocumentRepository.java`. */
@Repository
public class RagDocumentRepository
    implements RagActiveDocumentQueryPort, RagDocumentRetirementPort,
        RagDocumentIngestionPort, RagChatDocumentQueryPort, RagBenchmarkDocumentQueryPort,
        RagMaterialDocumentPort, RagVersionActivationPort, RagUnitOrderQueryPort {
  /** Índice de V75: como mucho una versión activa por material y cohorte. */
  private static final String ONE_ACTIVE_VERSION_INDEX = "rag_documents_one_active_version_idx";

  /** Cantidad de enlaces activos a partir de la cual el documento está compartido. */
  private static final long SHARED_ACTIVE_LINKS = 2;

  /** Columnas comunes de metadata (sin los bytes del PDF) usadas por los SELECT
   * de esta clase. */
  private static final String COLUMNS =
      "id, course_cohort_id, file_name, file_size_bytes, page_count, chunk_count, uploaded_at,"
          + " preview_text, active, source_type, version, content_id";

  /** Prefijo común de los SELECT de esta clase. */
  private static final String SELECT = "select ";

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
  @Override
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
  @Override
  public Optional<RagDocument> findById(UUID id) {
    return jdbc
        .query(
            SELECT + COLUMNS + " from llm.rag_documents where id = ?",
            (rs, rowNum) -> mapRow(rs),
            id)
        .stream()
        .findFirst();
  }

  /** Lista los documentos activos (no retirados) de una cohorte.
   * @param courseCohortId cohorte a consultar.
   * @return los documentos activos de la cohorte, más recientes primero. */
  @Override
  public List<RagDocument> findActiveByCourse(UUID courseCohortId) {
    return jdbc.query(
        SELECT
            + COLUMNS
            + " from llm.rag_documents where course_cohort_id = ? and active = true order by"
            + " uploaded_at desc",
        (rs, rowNum) -> mapRow(rs),
        courseCohortId);
  }

  /** Lista todas las versiones indexadas (activas e inactivas) de una cohorte,
   * excluyendo las retiradas: el docente necesita ver las pendientes de
   * activación antes de conmutarlas (Shadow Indexing, HU #4008).
   * @param courseCohortId cohorte a consultar.
   * @return las versiones de la cohorte, más recientes primero. */
  @Override
  public List<RagDocument> findAllByCourse(UUID courseCohortId) {
    return jdbc.query(
        SELECT
            + COLUMNS
            + " from llm.rag_documents where course_cohort_id = ? and retired_at is null"
            + " order by uploaded_at desc",
        (rs, rowNum) -> mapRow(rs),
        courseCohortId);
  }

  /** Obtiene los bytes del PDF de un documento.
   * @param id documento a consultar.
   * @return los bytes del PDF, o {@code null} si el documento no existe. */
  @Override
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
  @Override
  public void deactivate(UUID id) {
    jdbc.update("update llm.rag_documents set active = false where id = ?", id);
  }

  /** @param id documento a consultar
   * @return si la versión fue retirada explícitamente (#3986) */
  @Override
  public boolean isRetired(UUID id) {
    return Boolean.TRUE.equals(
        jdbc.queryForObject(
            "select retired_at is not null from llm.rag_documents where id = ?", Boolean.class, id));
  }

  /** Retiro explícito del material (#4008): además de desactivarlo, lo marca
   * como retirado para que {@link #activate} no pueda resucitarlo — a diferencia
   * de {@link #deactivate}, que sí es reversible (Shadow Indexing).
   * @param id documento a retirar. */
  @Override
  public void retire(UUID id) {
    jdbc.update(
        "update llm.rag_documents set active = false, retired_at = now() where id = ?", id);
  }

  /** Persiste un material (FILE/LINK/VIDEO) sin bytes de archivo (HU 4477) y
   * con el hash del contenido indexado (HU #3989, tarea 3994).
   * @param document metadata del documento
   * @param source material con su tipo, URL, identidad y versión
   * @param contentHash SHA-256 del contenido indexado, o {@code null}
   * @return el mismo documento recibido */
  @Override
  public RagDocument saveMaterial(
      RagDocument document, RagIngestionJob.Source source, String contentHash) {
    jdbc.update(
        "insert into llm.rag_documents (id, course_cohort_id, file_name, file_size_bytes,"
            + " page_count, chunk_count, uploaded_at, preview_text, active, source_type,"
            + " source_url, content_id, version, content_hash, object_ref, unit, topic) values (?, ?, ?, ?, ?, ?,"
            + " ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
        document.id(),
        document.courseCohortId(),
        document.fileName(),
        document.fileSizeBytes(),
        document.pageCount(),
        document.chunkCount(),
        document.uploadedAt(),
        document.previewText(),
        document.active(),
        source.sourceType().name(),
        source.objectRef() != null ? source.objectRef() : source.url(),
        source.contentId(),
        source.version(),
        contentHash,
        source.objectRef(),
        source.unit(),
        source.topic());
    return document;
  }

  /** @param courseCohortId cohorte propietaria.
   * @param contentId identidad del material en Tema 02.
   * @return la versión del documento servido por ese material, si lo hay. */
  @Override
  public Optional<Integer> activeVersion(UUID courseCohortId, String contentId) {
    return jdbc
        .query(
            "select d.version from llm.rag_documents d where d.course_cohort_id = ?"
                + " and d.active = true and (d.content_id = ? or exists (select 1 from"
                + " llm.rag_material_documents l where l.document_id = d.id and l.active and"
                + " l.course_cohort_id = d.course_cohort_id and l.content_id = ?))"
                + " order by d.version desc limit 1",
            (rs, rowNum) -> rs.getInt("version"),
            courseCohortId,
            contentId,
            contentId)
        .stream()
        .findFirst();
  }

  /** Busca los documentos activos servidos por un material: los de su
   * `content_id` o los que sirve por un enlace activo (dedup de contenido).
   * @param courseCohortId cohorte propietaria.
   * @param contentId identidad del material en Tema 02.
   * @return los documentos activos servidos por ese material. */
  @Override
  public List<RagDocument> findActiveByContent(UUID courseCohortId, String contentId) {
    return jdbc.query(
        SELECT
            + COLUMNS
            + " from llm.rag_documents d where d.course_cohort_id = ? and d.active = true"
            + " and (d.content_id = ? or exists (select 1 from llm.rag_material_documents l"
            + " where l.document_id = d.id and l.active and l.course_cohort_id = d.course_cohort_id"
            + " and l.content_id = ?))",
        (rs, rowNum) -> mapRow(rs),
        courseCohortId,
        contentId,
        contentId);
  }

  /** Versiones de un material que todavía pueden activarse o están activas
   * (#3983): todas las no retiradas, en cualquier estado.
   * @param courseCohortId cohorte propietaria
   * @param contentId identidad del material en Tema 02
   * @return las versiones no retiradas del material */
  @Override
  public List<RagDocument> findNotRetiredByContent(UUID courseCohortId, String contentId) {
    return jdbc.query(
        SELECT
            + COLUMNS
            + " from llm.rag_documents where course_cohort_id = ? and content_id = ?"
            + " and retired_at is null",
        (rs, rowNum) -> mapRow(rs),
        courseCohortId,
        contentId);
  }

  /** @param courseCohortId cohorte cuyo material se retira (#3985)
   * @return todas las versiones no retiradas de la cohorte, de cualquier material */
  @Override
  public List<RagDocument> findNotRetiredByCourse(UUID courseCohortId) {
    return jdbc.query(
        SELECT + COLUMNS + " from llm.rag_documents where course_cohort_id = ? and retired_at is null",
        (rs, rowNum) -> mapRow(rs),
        courseCohortId);
  }

  /** Versión no retirada ya indexada con ese hash (Tarea #4605, CA2); las
   * retiradas se excluyen porque no pueden reactivarse ({@link #activate}).
   * @param courseCohortId cohorte propietaria
   * @param contentId identidad del material en Tema 02
   * @param contentHash SHA-256 del contenido
   * @return la versión no retirada con ese hash, si ya fue indexada */
  @Override
  public Optional<RagDocument> findByContentAndHash(
      UUID courseCohortId, String contentId, String contentHash) {
    if (courseCohortId == null || contentId == null || contentHash == null) {
      return Optional.empty();
    }
    return jdbc
        .query(
            SELECT
                + COLUMNS
                + " from llm.rag_documents where course_cohort_id = ? and content_id = ?"
                + " and content_hash = ? and retired_at is null limit 1",
            (rs, rowNum) -> mapRow(rs),
            courseCohortId,
            contentId,
            contentHash)
        .stream()
        .findFirst();
  }

  /** @param courseCohortId cohorte propietaria
   * @param contentHash SHA-256 del contenido
   * @return el documento canónico no retirado de esa huella, o vacío */
  @Override
  public Optional<RagDocument> findNotRetiredByCourseAndHash(UUID courseCohortId, String contentHash) {
    if (courseCohortId == null || contentHash == null) {
      return Optional.empty();
    }
    return jdbc
        .query(
            SELECT
                + COLUMNS
                + " from llm.rag_documents where course_cohort_id = ? and content_hash = ?"
                + " and retired_at is null order by uploaded_at asc, id asc limit 1",
            (rs, rowNum) -> mapRow(rs),
            courseCohortId,
            contentHash)
        .stream()
        .findFirst();
  }

  /** @param courseCohortId cohorte propietaria
   * @param contentId identidad del material en Tema 02
   * @param documentId documento canónico del contenido
   * @param active si el material pasa a servir ese documento
   * @param metadata metadata propia de la subida, o {@code null} para conservarla */
  @Override
  public void linkMaterial(
      UUID courseCohortId,
      String contentId,
      UUID documentId,
      boolean active,
      RagMaterialDocumentPort.MaterialMetadata metadata) {
    if (courseCohortId == null || contentId == null || documentId == null) {
      return;
    }
    if (active) {
      // Un solo enlace activo por material: la versión que sirve.
      jdbc.update(
          "update llm.rag_material_documents set active = false where course_cohort_id = ?"
              + " and content_id = ? and document_id <> ?",
          courseCohortId,
          contentId,
          documentId);
    }
    if (metadata == null) {
      jdbc.update(
          "insert into llm.rag_material_documents (course_cohort_id, content_id, document_id, active)"
              + " values (?, ?, ?, ?) on conflict (course_cohort_id, content_id, document_id)"
              + " do update set active = excluded.active",
          courseCohortId,
          contentId,
          documentId,
          active);
      return;
    }
    // La metadata es del material, no del archivo: un mismo documento compartido
    // por dos unidades conserva la unidad de cada enlace. Si el valor entrante es
    // nulo, no se borra el que ya estaba (la unidad es opcional en el contrato).
    MaterialPlacement placement = metadata.placement();
    UUID courseSectionId = placement == null ? null : placement.courseSectionId();
    UUID unitSectionId = placement == null ? null : placement.unitSectionId();
    Integer unitOrder = placement == null ? null : placement.unitOrder();
    jdbc.update(
        "insert into llm.rag_material_documents (course_cohort_id, content_id, document_id,"
            + " active, file_name, unit, topic, course_section_id, unit_section_id, unit_order)"
            + " values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?) on conflict"
            + " (course_cohort_id, content_id, document_id) do update set active = excluded.active,"
            + " file_name = coalesce(excluded.file_name, llm.rag_material_documents.file_name),"
            + " unit = coalesce(excluded.unit, llm.rag_material_documents.unit),"
            + " topic = coalesce(excluded.topic, llm.rag_material_documents.topic),"
            + " course_section_id = coalesce(excluded.course_section_id, llm.rag_material_documents.course_section_id),"
            + " unit_section_id = coalesce(excluded.unit_section_id, llm.rag_material_documents.unit_section_id),"
            + " unit_order = coalesce(excluded.unit_order, llm.rag_material_documents.unit_order)",
        courseCohortId,
        contentId,
        documentId,
        active,
        metadata.fileName(),
        metadata.unit(),
        metadata.topic(),
        courseSectionId,
        unitSectionId,
        unitOrder);
    if (active) {
      syncCanonicalMetadataWhenSoleLink(courseCohortId, documentId, metadata);
    }
  }

  /** Mantiene la metadata del documento canónico para consumidores legacy, pero
   * solo cuando el material es el único que sirve ese documento. Si está
   * compartido, pisarla haría que una unidad viera la metadata de otra.
   * @param courseCohortId cohorte propietaria
   * @param documentId documento canónico
   * @param metadata metadata de la subida */
  private void syncCanonicalMetadataWhenSoleLink(
      UUID courseCohortId,
      UUID documentId,
      RagMaterialDocumentPort.MaterialMetadata metadata) {
    if (activeLinks(documentId) >= SHARED_ACTIVE_LINKS) {
      return;
    }
    jdbc.update(
        "update llm.rag_documents set file_name = coalesce(?, file_name),"
            + " unit = coalesce(?, unit), topic = coalesce(?, topic)"
            + " where id = ? and course_cohort_id = ?",
        metadata.fileName(),
        metadata.unit(),
        metadata.topic(),
        documentId,
        courseCohortId);
  }

  /** @param courseCohortId cohorte propietaria
   * @param contentId identidad del material
   * @return documentos no retirados enlazados al material */
  @Override
  public List<RagDocument> findLinkedToContent(UUID courseCohortId, String contentId) {
    return jdbc.query(
        SELECT
            + COLUMNS
            + " from llm.rag_documents d where d.course_cohort_id = ? and d.retired_at is null"
            + " and exists (select 1 from llm.rag_material_documents l"
            + " where l.course_cohort_id = d.course_cohort_id and l.content_id = ?"
            + " and l.document_id = d.id)",
        (rs, rowNum) -> mapRow(rs),
        courseCohortId,
        contentId);
  }

  /** @param documentId documento canónico
   * @return cuántos materiales siguen sirviendo el documento (enlaces activos) */
  @Override
  public long activeLinks(UUID documentId) {
    Long count =
        jdbc.queryForObject(
            "select count(*) from llm.rag_material_documents where document_id = ? and active",
            Long.class,
            documentId);
    return count == null ? 0L : count;
  }

  /** @param courseCohortId cohorte propietaria
   * @param courseSectionId sección del desafío cuyo orden se resuelve
   * @return el mayor orden de unidad entre los vínculos activos, o vacío */
  @Override
  public OptionalInt findUnitOrder(UUID courseCohortId, UUID courseSectionId) {
    if (courseCohortId == null || courseSectionId == null) {
      return OptionalInt.empty();
    }
    Integer maxOrder =
        jdbc.queryForObject(
            "select max(unit_order) from llm.rag_material_documents"
                + " where course_cohort_id = ? and active and unit_order is not null"
                + " and (course_section_id = ? or unit_section_id = ?)",
            Integer.class,
            courseCohortId,
            courseSectionId,
            courseSectionId);
    return maxOrder == null ? OptionalInt.empty() : OptionalInt.of(maxOrder);
  }

  /** @param courseCohortId cohorte propietaria
   * @param contentId identidad del material */
  @Override
  public void removeLinksForContent(UUID courseCohortId, String contentId) {
    // Un documento compartido con otro material activo sigue sirviéndose: se libera
    // del material que se retira para que éste no lo siga viendo como propio.
    jdbc.update(
        "update llm.rag_documents d set content_id = null where d.course_cohort_id = ?"
            + " and d.content_id = ? and d.retired_at is null and exists (select 1 from"
            + " llm.rag_material_documents l where l.document_id = d.id and l.active"
            + " and l.content_id <> ?)",
        courseCohortId,
        contentId,
        contentId);
    jdbc.update(
        "delete from llm.rag_material_documents where course_cohort_id = ? and content_id = ?",
        courseCohortId,
        contentId);
  }

  /** @param courseCohortId cohorte cuyos enlaces se quitan */
  @Override
  public void removeLinksForCourse(UUID courseCohortId) {
    jdbc.update(
        "delete from llm.rag_material_documents where course_cohort_id = ?", courseCohortId);
  }

  /** @param courseCohortId cohorte propietaria
   * @param contentHash huella del contenido */
  @Override
  public void lockContent(UUID courseCohortId, String contentHash) {
    lockContentHash(courseCohortId, contentHash);
  }

  /** @param courseCohortId cohorte propietaria
   * @param contentHash huella del contenido */
  @Override
  public void lockContentHash(UUID courseCohortId, String contentHash) {
    if (courseCohortId == null || contentHash == null || contentHash.isBlank()) {
      return;
    }
    jdbc.query(
        "select pg_advisory_xact_lock(hashtextextended(?, 0))",
        (RowCallbackHandler) rs -> { },
        "llm:rag-content:" + courseCohortId + ":" + contentHash);
  }

  /** @param courseCohortId cohorte propietaria
   * @param contentId identidad del material
   * @return huellas distintas de los documentos no retirados del material */
  @Override
  public List<String> contentHashesForContent(UUID courseCohortId, String contentId) {
    return jdbc.queryForList(
        "select distinct d.content_hash from llm.rag_documents d where d.course_cohort_id = ?"
            + " and d.content_hash is not null and d.retired_at is null and (d.content_id = ?"
            + " or exists (select 1 from llm.rag_material_documents l where l.document_id = d.id"
            + " and l.course_cohort_id = d.course_cohort_id and l.content_id = ?))"
            // Orden estable: dos retiros concurrentes toman los candados en el mismo orden.
            + " order by d.content_hash",
        String.class,
        courseCohortId,
        contentId,
        contentId);
  }

  /** @param courseCohortId cohorte propietaria
   * @param contentId identidad del material
   * @return documentos del material retirables (sin otro material activo) */
  @Override
  public List<RagDocument> findRetireableByContent(UUID courseCohortId, String contentId) {
    return jdbc.query(
        SELECT
            + COLUMNS
            + " from llm.rag_documents d where d.course_cohort_id = ? and d.retired_at is null"
            + " and (d.content_id = ? or exists (select 1 from llm.rag_material_documents l"
            + " where l.document_id = d.id and l.course_cohort_id = d.course_cohort_id"
            + " and l.content_id = ? and l.active))"
            + " and not exists (select 1 from llm.rag_material_documents other"
            + " where other.document_id = d.id and other.content_id <> ? and other.active)",
        (rs, rowNum) -> mapRow(rs),
        courseCohortId,
        contentId,
        contentId,
        contentId);
  }

  // La búsqueda por hash del indexador corre antes de vectorizar y sin lock:
  // dos procesos del mismo material la pasan a la vez y, sin este candado, los
  // dos guardarían sus fragmentos.
  /** Toma el candado del contenido hasta el fin de la transacción y repite la
   * búsqueda por huella (#7608, dedup Fase 2).
   * @param courseCohortId cohorte propietaria
   * @param contentId identidad del material
   * @param contentHash SHA-256 del contenido, o {@code null}
   * @throws MaterialAlreadyIndexedException si ya hay una versión con ese hash */
  @Override
  public void lockAndRequireNotIndexed(
      UUID courseCohortId, String contentId, String contentHash) {
    String lockKey =
        contentHash == null || contentHash.isBlank()
            ? "llm:rag-material:" + courseCohortId + ":" + contentId
            : "llm:rag-content:" + courseCohortId + ":" + contentHash;
    jdbc.query(
        "select pg_advisory_xact_lock(hashtextextended(?, 0))",
        (RowCallbackHandler) rs -> { },
        lockKey);
    Optional<RagDocument> existing =
        contentHash == null || contentHash.isBlank()
            ? findByContentAndHash(courseCohortId, contentId, contentHash)
            : findNotRetiredByCourseAndHash(courseCohortId, contentHash);
    existing.ifPresent(
        document -> {
          throw new MaterialAlreadyIndexedException(document);
        });
  }

  /** @param courseCohortId cohorte propietaria
   * @param contentId identidad del material
   * @param documentId documento que pasa a servir el material
   * @param metadata metadata de la subida, o {@code null} para conservarla */
  @Override
  @Transactional
  public void switchActiveDocument(
      UUID courseCohortId,
      String contentId,
      UUID documentId,
      RagMaterialDocumentPort.MaterialMetadata metadata) {
    replaceActiveMaterial(courseCohortId, contentId, documentId);
    linkMaterial(courseCohortId, contentId, documentId, true, metadata);
  }

  /** Shadow Indexing (CA3): desactiva la versión anterior del material y activa
   * la nueva. Un documento compartido con otro material activo no se desactiva:
   * se libera (`content_id` null) y sigue sirviéndolo.
   * @param courseCohortId cohorte propietaria.
   * @param contentId identidad del material que se reemplaza.
   * @param newDocumentId documento nuevo que pasa a estar activo. */
  @Transactional
  public void replaceActiveMaterial(UUID courseCohortId, String contentId, UUID newDocumentId) {
    jdbc.update(
        "update llm.rag_documents d set content_id = null where d.course_cohort_id = ?"
            + " and d.content_id = ? and d.active = true and exists (select 1 from"
            + " llm.rag_material_documents l where l.document_id = d.id and l.active"
            + " and l.content_id <> ?)",
        courseCohortId,
        contentId,
        contentId);
    jdbc.update(
        "update llm.rag_documents set active = false where course_cohort_id = ? and content_id = ?"
            + " and active = true",
        courseCohortId,
        contentId);
    jdbc.update("update llm.rag_documents set active = true where id = ?", newDocumentId);
  }

  /** Activa una versión de documento en la cohorte; si posee content_id reemplaza la
   * versión anterior activa (Shadow Indexing, HU #4008). Rechaza activar un
   * documento sin fragmentos o volver a una versión más vieja que la activa.
   * @param courseCohortId cohorte propietaria
   * @param documentId identificador del documento a activar
   * @return el documento releído ya con el estado activo resultante */
  @Transactional
  @Override
  public RagDocument activate(UUID courseCohortId, UUID documentId) {
    var target =
        jdbc.query(
            "select content_id, version, chunk_count, retired_at from llm.rag_documents where id = ?"
                + " and course_cohort_id = ?",
            rs -> {
              if (!rs.next()) {
                return null;
              }
              return new Target(
                  rs.getString("content_id"),
                  rs.getInt("version"),
                  rs.getInt("chunk_count"),
                  rs.getTimestamp("retired_at") != null);
            },
            documentId,
            courseCohortId);
    if (target == null) {
      throw new RagDocumentNotFoundException(documentId);
    }
    if (target.retired()) {
      throw new RagDocumentActivationException("El material fue retirado y no puede reactivarse");
    }
    if (target.chunkCount() <= 0) {
      throw new RagDocumentActivationException(
          "El documento no tiene fragmentos indexados y no puede activarse");
    }
    String contentId = target.contentId();
    if (contentId != null && !contentId.isBlank()) {
      Integer activeVersion = activeVersion(courseCohortId, contentId).orElse(null);
      if (activeVersion != null && activeVersion > target.version()) {
        throw new RagDocumentActivationException(
            "Ya existe una versión más nueva activa del material");
      }
      replaceActiveMaterial(courseCohortId, contentId, documentId);
      linkMaterial(courseCohortId, contentId, documentId, true);
    } else {
      jdbc.update(
          "update llm.rag_documents set active = true where id = ? and course_cohort_id = ?",
          documentId,
          courseCohortId);
    }
    // Relee el estado real ya persistido, en la misma transacción: la respuesta
    // no se fabrica a mano (S6, PR #96).
    return findById(documentId).orElseThrow(() -> new RagDocumentNotFoundException(documentId));
  }

  /** Identidad mínima de una versión a activar.
   * @param contentId identidad del material en Tema 02
   * @param version versión del material
   * @param chunkCount cantidad de fragmentos indexados
   * @param retired si la versión fue retirada explícitamente */
  private record Target(String contentId, int version, int chunkCount, boolean retired) { }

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
            rs.getString("preview_text"),
            rs.getString("source_type"),
            rs.getInt("version"),
            rs.getString("content_id")),
        new RagDocument.Lifecycle(rs.getBoolean("active")));
  }

  /** @param collision clave duplicada al escribir una versión
   * @return {@code true} si es el índice de una sola versión activa (V75) */
  public static boolean isOneActiveVersionCollision(DuplicateKeyException collision) {
    for (Throwable cause = collision; cause != null; cause = cause.getCause()) {
      String message = cause.getMessage();
      if (message != null && message.contains(ONE_ACTIVE_VERSION_INDEX)) {
        return true;
      }
    }
    return false;
  }
}
