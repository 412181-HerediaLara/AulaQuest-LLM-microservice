package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.help;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpManualRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManual;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpPublishReport;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpScope;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpSourceFormat;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import java.sql.Timestamp;
import java.time.Instant;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/** Repositorio JDBC de manuales de ayuda. */
@Repository
public class JdbcHelpManualRepository implements HelpManualRepositoryPort {

  /** Plantilla JDBC de acceso a base de datos. */
  private final JdbcTemplate jdbc;

  /** Tamaño inicial del StringBuilder para listar manuales. */
  private static final int INITIAL_STRING_BUILDER_SIZE = 256;

  /** Columnas del listado: sin el PDF, que se sirve aparte en la vista previa. */
  private static final String LIST_COLUMNS =
      "SELECT id, scope, organization_id, audience, version, status, file_name, file_size_bytes, "
          + "page_count, chunk_count, ''::bytea AS pdf_bytes, failure_reason, uploaded_by, "
          + "created_at, activated_at, source_format, publish_report";

  /** Alta con formato de origen y reporte de publicación. */
  private static final String INSERT_WITH_FORMAT = """
      INSERT INTO llm.help_manuals (
        id, scope, organization_id, audience, version, status,
        file_name, file_size_bytes, page_count, chunk_count,
        pdf_bytes, failure_reason, uploaded_by, created_at, activated_at,
        source_format, publish_report
      ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb)
      """;

  /** Serializador del reporte de publicación, con claves snake_case. */
  private static final ObjectMapper JSON = new ObjectMapper()
      .setPropertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE);

  /** Mapeador de filas de llm.help_manuals. */
  private final RowMapper<HelpManual> rowMapper = (rs, rowNum) -> {
    UUID id = rs.getObject("id", UUID.class);
    HelpScope scope = HelpScope.valueOf(rs.getString("scope"));
    UUID orgId = rs.getObject("organization_id", UUID.class);
    HelpAudience audience = HelpAudience.valueOf(rs.getString("audience"));
    int version = rs.getInt("version");
    HelpManualStatus status = HelpManualStatus.valueOf(rs.getString("status"));
    String fileName = rs.getString("file_name");
    long fileSizeBytes = rs.getLong("file_size_bytes");
    int pageCount = rs.getInt("page_count");
    int chunkCount = rs.getInt("chunk_count");
    byte[] pdfBytes = rs.getBytes("pdf_bytes");
    String failureReason = rs.getString("failure_reason");
    UUID uploadedBy = rs.getObject("uploaded_by", UUID.class);
    Timestamp createdAtTs = rs.getTimestamp("created_at");
    Instant createdAt = createdAtTs != null ? createdAtTs.toInstant() : null;
    Timestamp activatedAtTs = rs.getTimestamp("activated_at");
    Instant activatedAt = activatedAtTs != null ? activatedAtTs.toInstant() : null;
    String format = rs.getString("source_format");
    HelpSourceFormat sourceFormat = format == null ? HelpSourceFormat.PDF : HelpSourceFormat.valueOf(format);

    return new HelpManual(
        id, scope, orgId, audience, version, status, fileName, fileSizeBytes,
        pageCount, chunkCount, pdfBytes, failureReason, uploadedBy, createdAt, activatedAt,
        sourceFormat, readReport(rs.getString("publish_report")));
  };

  /** @param jdbcParam plantilla JDBC */
  public JdbcHelpManualRepository(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** Guarda un manual nuevo.
   * @param manual entidad a persistir
   * @return entidad persistida
   */
  @Override
  public HelpManual save(HelpManual manual) {
    Timestamp created = manual.createdAt() != null
        ? Timestamp.from(manual.createdAt()) : Timestamp.from(Instant.now());
    Timestamp activated = manual.activatedAt() != null ? Timestamp.from(manual.activatedAt()) : null;
    boolean defaults = manual.sourceFormat() == HelpSourceFormat.PDF && manual.report() == null;
    String sql = """
        INSERT INTO llm.help_manuals (
          id, scope, organization_id, audience, version, status,
          file_name, file_size_bytes, page_count, chunk_count,
          pdf_bytes, failure_reason, uploaded_by, created_at, activated_at
        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
        """;
    if (defaults) {
      jdbc.update(
          sql,
          manual.id(), manual.scope().name(), manual.organizationId(),
          manual.audience().name(), manual.version(), manual.status().name(),
          manual.fileName(), manual.fileSizeBytes(), manual.pageCount(),
          manual.chunkCount(), manual.pdfBytes(), manual.failureReason(),
          manual.uploadedBy(), created, activated);
      return manual;
    }
    jdbc.update(
        INSERT_WITH_FORMAT,
        manual.id(), manual.scope().name(), manual.organizationId(),
        manual.audience().name(), manual.version(), manual.status().name(),
        manual.fileName(), manual.fileSizeBytes(), manual.pageCount(),
        manual.chunkCount(), manual.pdfBytes(), manual.failureReason(),
        manual.uploadedBy(), created, activated,
        manual.sourceFormat().name(), writeReport(manual.report()));
    return manual;
  }

  /** Busca un manual por id.
   * @param id identificador único
   * @return manual si existe
   */
  @Override
  public Optional<HelpManual> findById(UUID id) {
    String sql = "SELECT * FROM llm.help_manuals WHERE id = ?";
    try {
      return Optional.ofNullable(jdbc.queryForObject(sql, rowMapper, id));
    } catch (EmptyResultDataAccessException e) {
      return Optional.empty();
    }
  }

  /** Busca un manual por id sin traer el PDF.
   * @param id identificador único
   * @return manual sin bytes si existe
   */
  @Override
  public Optional<HelpManual> findSummaryById(UUID id) {
    try {
      return Optional.ofNullable(
          jdbc.queryForObject(LIST_COLUMNS + " FROM llm.help_manuals WHERE id = ?", rowMapper, id));
    } catch (EmptyResultDataAccessException e) {
      return Optional.empty();
    }
  }

  /** Obtiene la siguiente versión correlativa.
   * @param audiencia audiencia
   * @param organizationId organización o null para plataforma
   * @return siguiente versión
   */
  @Override
  public int nextVersion(HelpAudience audiencia, UUID organizationId) {
    if (organizationId == null) {
      String sql = "SELECT COALESCE(MAX(version), 0) + 1 FROM llm.help_manuals WHERE audience = ? AND organization_id IS NULL";
      Integer version = jdbc.queryForObject(sql, Integer.class, audiencia.name());
      return version != null ? version : 1;
    } else {
      String sql = "SELECT COALESCE(MAX(version), 0) + 1 FROM llm.help_manuals WHERE audience = ? AND organization_id = ?";
      Integer version = jdbc.queryForObject(sql, Integer.class, audiencia.name(), organizationId);
      return version != null ? version : 1;
    }
  }

  /** Busca versión activa.
   * @param audiencia audiencia
   * @param organizationId organización o null para plataforma
   * @return manual activo si existe
   */
  @Override
  public Optional<HelpManual> findActive(HelpAudience audiencia, UUID organizationId) {
    String sql = organizationId == null
        ? "SELECT * FROM llm.help_manuals WHERE audience = ? AND status = 'ACTIVE' AND organization_id IS NULL"
        : "SELECT * FROM llm.help_manuals WHERE audience = ? AND status = 'ACTIVE' AND organization_id = ?";
    try {
      HelpManual result = organizationId == null
          ? jdbc.queryForObject(sql, rowMapper, audiencia.name())
          : jdbc.queryForObject(sql, rowMapper, audiencia.name(), organizationId);
      return Optional.ofNullable(result);
    } catch (EmptyResultDataAccessException e) {
      return Optional.empty();
    }
  }

  /** Manual activo sin PDF: el de la organización o, si no hay, el de plataforma.
   * @param audiencia audiencia
   * @param organizationId organización del llamador
   * @return manual sin bytes, si existe
   */
  @Override
  public Optional<HelpManual> findActiveSummary(HelpAudience audiencia, UUID organizationId) {
    String sql = LIST_COLUMNS + " FROM llm.help_manuals WHERE audience = ? AND status = 'ACTIVE' "
        + "AND (organization_id = ? OR organization_id IS NULL) ORDER BY (organization_id IS NULL) LIMIT 1";
    return jdbc.query(sql, rowMapper, audiencia.name(), organizationId).stream().findFirst();
  }

  /** Activa un manual que sigue en INDEXING.
   * @param id identificador
   * @param at instante de activación
   * @return 1 si se activó
   */
  @Override
  public int activateIfIndexing(UUID id, Instant at) {
    return jdbc.update("UPDATE llm.help_manuals SET status = 'ACTIVE', failure_reason = NULL, activated_at = ? "
        + "WHERE id = ? AND status = 'INDEXING'", Timestamp.from(at), id);
  }

  /** Borra los manuales anteriores del rol.
   * @param audiencia audiencia
   * @param organizationId organización o null para plataforma
   * @param keepId manual que se conserva
   * @return cantidad borrada
   */
  @Override
  public int deleteSuperseded(HelpAudience audiencia, UUID organizationId, UUID keepId) {
    String base = "DELETE FROM llm.help_manuals WHERE audience = ? AND id <> ? AND status <> 'INDEXING' AND ";
    return organizationId == null
        ? jdbc.update(base + "organization_id IS NULL", audiencia.name(), keepId)
        : jdbc.update(base + "organization_id = ?", audiencia.name(), keepId, organizationId);
  }

  /** Borra un manual.
   * @param id identificador
   */
  @Override
  public void deleteById(UUID id) {
    jdbc.update("DELETE FROM llm.help_manuals WHERE id = ?", id);
  }

  /** Indica si hay una indexación en curso del rol.
   * @param audiencia audiencia
   * @param organizationId organización o null para plataforma
   * @return true si existe
   */
  @Override
  public boolean existsIndexing(HelpAudience audiencia, UUID organizationId) {
    String base = "SELECT COUNT(*) FROM llm.help_manuals WHERE audience = ? AND status = 'INDEXING' AND ";
    Integer count = organizationId == null
        ? jdbc.queryForObject(base + "organization_id IS NULL", Integer.class, audiencia.name())
        : jdbc.queryForObject(base + "organization_id = ?", Integer.class, audiencia.name(), organizationId);
    return count != null && count > 0;
  }

  /** Registra el avance de la indexación.
   * @param id identificador
   * @param at instante
   */
  @Override
  public void touchProgress(UUID id, Instant at) {
    jdbc.update("UPDATE llm.help_manuals SET progress_at = ? WHERE id = ?", Timestamp.from(at), id);
  }

  /** Actualiza estado y motivo de fallo.
   * @param id identificador
   * @param status nuevo estado
   * @param failureReason motivo o null
   * @param activatedAt instante o null
   */
  @Override
  public void updateStatus(UUID id, HelpManualStatus status, String failureReason, Instant activatedAt) {
    String sql = "UPDATE llm.help_manuals SET status = ?, failure_reason = ?, activated_at = ? WHERE id = ?";
    jdbc.update(
        sql,
        status.name(),
        failureReason,
        activatedAt != null ? Timestamp.from(activatedAt) : null,
        id);
  }

  /** Actualiza conteos de páginas y fragmentos.
   * @param id identificador
   * @param pageCount páginas
   * @param chunkCount fragmentos
   */
  @Override
  public void updateCounts(UUID id, int pageCount, int chunkCount) {
    String sql = "UPDATE llm.help_manuals SET page_count = ?, chunk_count = ? WHERE id = ?";
    jdbc.update(sql, pageCount, chunkCount, id);
  }

  /** Lista manuales con filtros opcionales.
   * @param audiencia filtro o null
   * @param status filtro o null
   * @param organizationId filtro o null para globales
   * @return lista ordenada
   */
  @Override
  public List<HelpManual> findAll(HelpAudience audiencia, HelpManualStatus status, UUID organizationId) {
    StringBuilder sql = new StringBuilder(INITIAL_STRING_BUILDER_SIZE);
    sql.append(LIST_COLUMNS).append(" FROM llm.help_manuals WHERE 1=1");
    List<Object> params = new ArrayList<>();

    if (audiencia != null) {
      sql.append(" AND audience = ?");
      params.add(audiencia.name());
    }
    if (status != null) {
      sql.append(" AND status = ?");
      params.add(status.name());
    }
    if (organizationId == null) {
      sql.append(" AND organization_id IS NULL");
    } else {
      sql.append(" AND organization_id = ?");
      params.add(organizationId);
    }
    sql.append(" ORDER BY audience ASC, version DESC");

    return jdbc.query(sql.toString(), rowMapper, params.toArray());
  }

  /** Falla las indexaciones sin avance.
   * @param cutoff corte de último avance
   * @param reason motivo de fallo
   * @return cantidad afectada
   */
  @Override
  public int failStaleIndexing(Instant cutoff, String reason) {
    // Un solo hilo indexa: si otra avanzó desde el corte, las demás esperan.
    String sql = "UPDATE llm.help_manuals SET status = 'FAILED', failure_reason = ? "
        + "WHERE status = 'INDEXING' AND progress_at < ? "
        + "AND NOT EXISTS (SELECT 1 FROM llm.help_manuals r WHERE r.status = 'INDEXING' AND r.progress_at >= ?)";
    Timestamp limit = Timestamp.from(cutoff);
    return jdbc.update(sql, reason, limit, limit);
  }

  private static String writeReport(HelpPublishReport report) {
    if (report == null) {
      return null;
    }
    try {
      return JSON.writeValueAsString(report);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException("No se pudo serializar el reporte de publicación", e);
    }
  }

  private static HelpPublishReport readReport(String json) throws SQLException {
    if (json == null) {
      return null;
    }
    try {
      return JSON.readValue(json, HelpPublishReport.class);
    } catch (JsonProcessingException e) {
      throw new SQLException("Reporte de publicación ilegible", e);
    }
  }
}
