package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.help;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.help.HelpManualChunkRepositoryPort;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpAudience;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpBlockType;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpFeatureRef;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpManualChunk;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpSectionRef;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpSearchResult;
import com.pgvector.PGvector;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

/** Repositorio JDBC de fragmentos. */
@Repository
public class JdbcHelpManualChunkRepository implements HelpManualChunkRepositoryPort {

  /** Plantilla JDBC. */
  private final JdbcTemplate jdbc;

  /** Un solo manual: el de la organización o, si no, el de plataforma. */
  private static final String PREFERRED_MANUAL = """
      AND m.id = (
        SELECT p.id FROM llm.help_manuals p
        WHERE p.status = 'ACTIVE' AND p.audience = ?
          AND (p.organization_id = ? OR p.organization_id IS NULL)
        ORDER BY (p.organization_id IS NULL) LIMIT 1)
      """;

  /** Condición común: manual activo de la audiencia, global o de la organización. */
  private static final String ACTIVE_SCOPE = """
      WHERE m.status = 'ACTIVE'
        AND m.audience = ?
        AND (m.organization_id = ? OR m.organization_id IS NULL)
      """;

  /** Mapeador de la ubicación dentro del manual. */
  private final RowMapper<HelpSectionRef> sectionMapper = (rs, rowNum) -> new HelpSectionRef(
      rs.getInt("group_number"), rs.getString("group_title"), rs.getString("feature_number"),
      rs.getString("feature_title"), HelpBlockType.valueOf(rs.getString("block_type")));

  /** Mapeador de filas de búsqueda. */
  private final RowMapper<HelpSearchResult> searchRowMapper = (rs, rowNum) -> {
    UUID chunkId = rs.getObject("id", UUID.class);
    UUID manualId = rs.getObject("manual_id", UUID.class);
    int pageNumber = rs.getInt("page_number");
    int chunkIndex = rs.getInt("chunk_index");
    String content = rs.getString("content");
    double similarity = rs.getDouble("similarity");
    return new HelpSearchResult(
        chunkId, manualId, pageNumber, chunkIndex, content, sectionMapper.mapRow(rs, rowNum), similarity);
  };

  /** @param jdbcParam plantilla */
  public JdbcHelpManualChunkRepository(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** Inserta fragmentos.
   * @param chunks fragmentos
   */
  @Override
  public void saveAll(List<HelpManualChunk> chunks) {
    if (chunks == null || chunks.isEmpty()) {
      return;
    }
    String sql = """
        INSERT INTO llm.help_manual_chunks (
          id, manual_id, page_number, chunk_index, content,
          group_number, group_title, feature_number, feature_title, block_type, embedding
        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
        """;
    List<Object[]> batchArgs = chunks.stream().map(chunk -> {
      PGvector vector = chunk.embedding() != null ? new PGvector(chunk.embedding()) : null;
      return new Object[] {
          chunk.id(), chunk.manualId(), chunk.pageNumber(),
          chunk.chunkIndex(), chunk.content(),
          chunk.section().groupNumber(), chunk.section().groupTitle(), chunk.section().featureNumber(),
          chunk.section().featureTitle(), chunk.section().blockType().name(), vector
      };
    }).collect(Collectors.toList());
    jdbc.batchUpdate(sql, batchArgs);
  }

  /** Búsqueda semántica.
   * @param audiencia audiencia
   * @param organizationId organización
   * @param queryVector vector
   * @param topK máximo
   * @return fragmentos
   */
  @Override
  public List<HelpSearchResult> searchTopK(
      HelpAudience audiencia,
      UUID organizationId,
      float[] queryVector,
      int topK) {

    if (audiencia == null || queryVector == null || topK <= 0) {
      return Collections.emptyList();
    }

    PGvector pgVector = new PGvector(queryVector);

    String sql = """
        SELECT c.id, c.manual_id, c.page_number, c.chunk_index, c.content,
               c.group_number, c.group_title, c.feature_number, c.feature_title, c.block_type,
               (1 - (c.embedding OPERATOR(llm.<=>) ?)) AS similarity
        FROM llm.help_manual_chunks c
        JOIN llm.help_manuals m ON m.id = c.manual_id
        WHERE m.status = 'ACTIVE'
          AND m.audience = ?
          AND m.id = (
            SELECT p.id FROM llm.help_manuals p
            WHERE p.status = 'ACTIVE' AND p.audience = ?
              AND (p.organization_id = ? OR p.organization_id IS NULL)
            ORDER BY (p.organization_id IS NULL) LIMIT 1)
          AND c.embedding IS NOT NULL
        ORDER BY c.embedding OPERATOR(llm.<=>) ?
        LIMIT ?
        """;

    return jdbc.query(
        sql,
        searchRowMapper,
        pgVector,
        audiencia.name(),
        audiencia.name(),
        organizationId,
        pgVector,
        topK);
  }

  /** Elimina fragmentos de manual.
   * @param manualId id
   */
  @Override
  public void deleteByManualId(UUID manualId) {
    String sql = "DELETE FROM llm.help_manual_chunks WHERE manual_id = ?";
    jdbc.update(sql, manualId);
  }

  /** Bloques de una funcionalidad.
   * @param audiencia audiencia
   * @param organizationId organización
   * @param featureNumber clave de funcionalidad
   * @return bloques en orden
   */
  @Override
  public List<HelpManualChunk> findFeatureBlocks(
      HelpAudience audiencia, UUID organizationId, String featureNumber) {
    String sql = """
        SELECT c.id, c.manual_id, c.page_number, c.chunk_index, c.content,
               c.group_number, c.group_title, c.feature_number, c.feature_title, c.block_type
        FROM llm.help_manual_chunks c
        JOIN llm.help_manuals m ON m.id = c.manual_id
        """ + ACTIVE_SCOPE + " AND c.feature_number = ?"
        + " ORDER BY (m.organization_id IS NULL), c.manual_id, c.chunk_index";
    List<HelpManualChunk> rows = jdbc.query(sql, (rs, rowNum) -> new HelpManualChunk(
        rs.getObject("id", UUID.class), rs.getObject("manual_id", UUID.class), rs.getInt("page_number"),
        rs.getInt("chunk_index"), rs.getString("content"), sectionMapper.mapRow(rs, rowNum), null),
        audiencia.name(), organizationId, featureNumber);
    // Una funcionalidad pertenece a un solo manual.
    return rows.isEmpty() ? rows : rows.stream()
        .filter(chunk -> chunk.manualId().equals(rows.get(0).manualId())).toList();
  }

  /** Funcionalidades del manual activo.
   * @param audiencia audiencia
   * @param organizationId organización
   * @param groupNumber grupo o null
   * @return funcionalidades en orden
   */
  @Override
  public List<HelpFeatureRef> listFeatures(HelpAudience audiencia, UUID organizationId, Integer groupNumber) {
    String sql = """
        SELECT c.group_number, c.group_title, c.feature_number, c.feature_title
        FROM llm.help_manual_chunks c
        JOIN llm.help_manuals m ON m.id = c.manual_id
        """ + ACTIVE_SCOPE + PREFERRED_MANUAL + (groupNumber == null ? "" : " AND c.group_number = ?")
        + " GROUP BY c.group_number, c.group_title, c.feature_number, c.feature_title"
        + " ORDER BY MIN(c.chunk_index)";
    Object[] params = groupNumber == null
        ? new Object[] {audiencia.name(), organizationId, audiencia.name(), organizationId}
        : new Object[] {audiencia.name(), organizationId, audiencia.name(), organizationId, groupNumber};
    return jdbc.query(sql, (rs, rowNum) -> new HelpFeatureRef(
        rs.getInt("group_number"), rs.getString("group_title"),
        rs.getString("feature_number"), rs.getString("feature_title")), params);
  }

  /** Texto del apartado de lógica de cada funcionalidad del manual activo.
   * @param audiencia audiencia
   * @param organizationId organización
   * @return texto por clave de funcionalidad, en orden
   */
  @Override
  public Map<String, String> listFeaturePurposes(HelpAudience audiencia, UUID organizationId) {
    String sql = """
        SELECT c.feature_number, c.content
        FROM llm.help_manual_chunks c
        JOIN llm.help_manuals m ON m.id = c.manual_id
        """ + ACTIVE_SCOPE + PREFERRED_MANUAL + " AND c.block_type = 'LOGICA' ORDER BY c.chunk_index";
    Map<String, String> purposes = new LinkedHashMap<>();
    jdbc.query(sql, rs -> {
      purposes.putIfAbsent(rs.getString("feature_number"), rs.getString("content"));
    }, audiencia.name(), organizationId, audiencia.name(), organizationId);
    return purposes;
  }
}
