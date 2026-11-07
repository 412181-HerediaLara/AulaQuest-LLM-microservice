package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.help;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpManualRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManual;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualStatus;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpScope;
import java.sql.Timestamp;
import java.time.Instant;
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
          + "created_at, activated_at";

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

    return new HelpManual(
        id, scope, orgId, audience, version, status, fileName, fileSizeBytes,
        pageCount, chunkCount, pdfBytes, failureReason, uploadedBy, createdAt, activatedAt);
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
    String sql = """
        INSERT INTO llm.help_manuals (
          id, scope, organization_id, audience, version, status,
          file_name, file_size_bytes, page_count, chunk_count,
          pdf_bytes, failure_reason, uploaded_by, created_at, activated_at
        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
        """;
    jdbc.update(
        sql,
        manual.id(), manual.scope().name(), manual.organizationId(),
        manual.audience().name(), manual.version(), manual.status().name(),
        manual.fileName(), manual.fileSizeBytes(), manual.pageCount(),
        manual.chunkCount(), manual.pdfBytes(), manual.failureReason(),
        manual.uploadedBy(),
        manual.createdAt() != null ? Timestamp.from(manual.createdAt()) : Timestamp.from(Instant.now()),
        manual.activatedAt() != null ? Timestamp.from(manual.activatedAt()) : null);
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

  /** Marca versiones activas previas como RETIRED.
   * @param audiencia audiencia
   * @param organizationId organización o null para plataforma
   * @return cantidad retirados
   */
  @Override
  public int retireActive(HelpAudience audiencia, UUID organizationId) {
    String sql = organizationId == null
        ? "UPDATE llm.help_manuals SET status = 'RETIRED' WHERE audience = ? AND status = 'ACTIVE' AND organization_id IS NULL"
        : "UPDATE llm.help_manuals SET status = 'RETIRED' WHERE audience = ? AND status = 'ACTIVE' AND organization_id = ?";
    return organizationId == null
        ? jdbc.update(sql, audiencia.name())
        : jdbc.update(sql, audiencia.name(), organizationId);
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

  /** Falla las indexaciones abandonadas.
   * @param cutoff corte de antigüedad
   * @param reason motivo de fallo
   * @return cantidad afectada
   */
  @Override
  public int failStaleIndexing(Instant cutoff, String reason) {
    String sql = "UPDATE llm.help_manuals SET status = 'FAILED', failure_reason = ? "
        + "WHERE status = 'INDEXING' AND created_at < ?";
    return jdbc.update(sql, reason, Timestamp.from(cutoff));
  }
}
