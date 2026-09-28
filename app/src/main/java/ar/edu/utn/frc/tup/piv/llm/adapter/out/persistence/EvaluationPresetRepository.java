package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.EvaluationPreset;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.PresetDetail;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.PresetSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.PresetVisibility;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Persistence boundary for community evaluation presets. */
@Repository
public class EvaluationPresetRepository {

  /** Maximum length for preset name. */
  private static final int MAX_NAME_LENGTH = 180;
  /** Maximum length for preset description. */
  private static final int MAX_DESCRIPTION_LENGTH = 2000;

  /** JDBC access to the service's own datasource. */
  private final JdbcTemplate jdbc;
  /** JSON serializer/deserializer. */
  private final ObjectMapper mapper;

  /**
   * Creates a new evaluation preset repository.
   * @param jdbcParam JDBC template
   * @param mapperParam object mapper
   */
  public EvaluationPresetRepository(JdbcTemplate jdbcParam, ObjectMapper mapperParam) {
    this.jdbc = jdbcParam;
    this.mapper = mapperParam;
  }

  /**
   * Finds presets available to the given user.
   * @param currentUserId user ID
   * @param query optional search query
   * @param page page number
   * @param size page size
   * @return list of preset summaries
   */
  public List<PresetSummary> findAvailable(UUID currentUserId, String query, int page, int size) {
    String q = normalizedQuery(query);
    String sql = q == null
        ? """
          select id, curso_cohorte_id, name, description, visibility, rubric_version_id,
                 golden_set_version_id, created_by_user_id, created_at
          from llm.evaluation_presets
          where visibility = 'INSTITUTIONAL' or visibility = 'COURSE' or author_user_id = ?
          order by created_at desc
          limit ? offset ?
          """
        : """
          select id, curso_cohorte_id, name, description, visibility, rubric_version_id,
                 golden_set_version_id, created_by_user_id, created_at
          from llm.evaluation_presets
          where (visibility = 'INSTITUTIONAL' or visibility = 'COURSE' or author_user_id = ?)
            and (name ilike ? or description ilike ?)
          order by created_at desc
          limit ? offset ?
          """;
    Object[] args = q == null
        ? new Object[]{currentUserId, size, page * size}
        : new Object[]{currentUserId, q, q, size, page * size};
    return jdbc.query(sql, this::summaryRow, args);
  }

  /**
   * Counts presets available to the given user.
   * @param currentUserId user ID
   * @param query optional search query
   * @return count
   */
  public int countAvailable(UUID currentUserId, String query) {
    String q = normalizedQuery(query);
    String sql = q == null
        ? "select count(*) from llm.evaluation_presets "
            + "where visibility = 'INSTITUTIONAL' or visibility = 'COURSE' or author_user_id = ?"
        : "select count(*) from llm.evaluation_presets "
            + "where (visibility = 'INSTITUTIONAL' or visibility = 'COURSE' or author_user_id = ?) "
            + "and (name ilike ? or description ilike ?)";
    Object[] args = q == null ? new Object[]{currentUserId} : new Object[]{currentUserId, q, q};
    Integer count = jdbc.queryForObject(sql, Integer.class, args);
    return count == null ? 0 : count;
  }

  /**
   * Finds a preset by ID if visible to the given user.
   * @param id preset ID
   * @param currentUserId user ID
   * @return preset detail if visible
   */
  public Optional<PresetDetail> findByIdAndVisible(UUID id, UUID currentUserId) {
    List<PresetDetail> details = jdbc.query("""
        select id, curso_cohorte_id, name, description, visibility, rubric_version_id,
               golden_set_version_id, created_by_user_id, created_at, updated_at,
               rubric_snapshot, golden_set_snapshot
        from llm.evaluation_presets
        where id = ? and (visibility = 'INSTITUTIONAL' or visibility = 'COURSE' or author_user_id = ?)
        """, this::detailRow, id, currentUserId);
    return details.stream().findFirst();
  }

  /**
   * Saves a new evaluation preset.
   * @param preset preset to save
   * @return saved preset
   */
  public EvaluationPreset save(EvaluationPreset preset) {
    jdbc.update("""
        insert into llm.evaluation_presets
          (id, curso_cohorte_id, name, description, visibility, rubric_version_id,
           golden_set_version_id, created_by_user_id)
        values (?, ?, ?, ?, ?::text, ?, ?, ?)
        """,
        preset.id(),
        preset.cursoCohorteId(),
        truncate(preset.name(), MAX_NAME_LENGTH),
        preset.description() == null ? null : truncate(preset.description(), MAX_DESCRIPTION_LENGTH),
        preset.visibility().name(),
        preset.rubricVersionId(),
        preset.goldenSetVersionId(),
        preset.createdByUserId());
    return preset;
  }

  @SuppressWarnings("PMD.UnusedFormalParameter")
  private PresetSummary summaryRow(ResultSet rs, int rowNum) throws SQLException {
    return new PresetSummary(
        UUID.fromString(rs.getString("id")),
        UUID.fromString(rs.getString("curso_cohorte_id")),
        rs.getString("name"),
        rs.getString("description"),
        PresetVisibility.valueOf(rs.getString("visibility")),
        UUID.fromString(rs.getString("rubric_version_id")),
        UUID.fromString(rs.getString("golden_set_version_id")),
        UUID.fromString(rs.getString("created_by_user_id")),
        instant(rs.getTimestamp("created_at")));
  }

  @SuppressWarnings("PMD.UnusedFormalParameter")
  private PresetDetail detailRow(ResultSet rs, int rowNum) throws SQLException {
    return new PresetDetail(
        UUID.fromString(rs.getString("id")),
        UUID.fromString(rs.getString("curso_cohorte_id")),
        rs.getString("name"),
        rs.getString("description"),
        PresetVisibility.valueOf(rs.getString("visibility")),
        UUID.fromString(rs.getString("rubric_version_id")),
        UUID.fromString(rs.getString("golden_set_version_id")),
        UUID.fromString(rs.getString("created_by_user_id")),
        instant(rs.getTimestamp("created_at")),
        instant(rs.getTimestamp("updated_at")),
        jsonNode(rs.getString("rubric_snapshot")),
        rs.getString("golden_set_snapshot") == null ? null : jsonNode(rs.getString("golden_set_snapshot")));
  }

  private JsonNode jsonNode(String value) {
    try {
      return mapper.readTree(value);
    } catch (Exception exception) {
      throw new IllegalStateException("No se pudo leer un snapshot almacenado", exception);
    }
  }

  private Instant instant(Timestamp timestamp) {
    return timestamp == null ? null : timestamp.toInstant();
  }

  private String normalizedQuery(String query) {
    if (query == null || query.isBlank()) {
      return null;
    }
    String trimmed = query.trim();
    return "%" + trimmed + "%";
  }

  private String truncate(String value, int maxLength) {
    if (value == null || value.length() <= maxLength) {
      return value;
    }
    return value.substring(0, maxLength);
  }
}
