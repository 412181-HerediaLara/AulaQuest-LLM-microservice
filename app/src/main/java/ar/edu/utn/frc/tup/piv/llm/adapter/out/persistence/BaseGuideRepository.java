package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.BaseGuidePort;
import ar.edu.utn.frc.tup.piv.llm.domain.baseguide.BaseGuideHash;
import ar.edu.utn.frc.tup.piv.llm.domain.baseguide.BaseGuideSource;
import ar.edu.utn.frc.tup.piv.llm.domain.baseguide.BaseGuideVersion;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * Persistencia JDBC de las versiones de la guía base y de la que congeló cada
 * calibración.
 */
@Repository
public class BaseGuideRepository implements BaseGuidePort {
  /** Columnas de una versión. */
  private static final String COLUMNS = """
      id, organization_id, version, source, body, content_hash, reason, created_by, reverted_from,
      floor_changed, created_at""";
  /** Lectura de una fila de versión. */
  private static final RowMapper<BaseGuideVersion> MAPPER = (rs, row) -> map(rs);

  /** Ejecutor SQL. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam ejecutor SQL */
  public BaseGuideRepository(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** {@inheritDoc} */
  @Override
  public Optional<BaseGuideVersion> latest(UUID organizationId) {
    return jdbc.query("SELECT " + COLUMNS + " FROM llm.evaluator_base_guide_versions WHERE organization_id = ?"
        + " ORDER BY version DESC LIMIT 1", MAPPER, organizationId).stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public Optional<BaseGuideVersion> find(UUID organizationId, int number) {
    return jdbc.query("SELECT " + COLUMNS + " FROM llm.evaluator_base_guide_versions"
        + " WHERE organization_id = ? AND version = ?", MAPPER, organizationId, number).stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public List<BaseGuideVersion> history(UUID organizationId) {
    return jdbc.query("SELECT " + COLUMNS + " FROM llm.evaluator_base_guide_versions WHERE organization_id = ?"
        + " ORDER BY version DESC", MAPPER, organizationId);
  }

  /** {@inheritDoc} */
  @Override
  @Transactional
  public Optional<BaseGuideVersion> append(NewVersion version, int expectedLatest) {
    jdbc.queryForObject("SELECT pg_advisory_xact_lock(hashtextextended(?, 0)) IS NULL", Boolean.class,
        "base-guide:" + version.organizationId());
    int current = latest(version.organizationId()).map(BaseGuideVersion::number).orElse(0);
    if (current != expectedLatest) {
      return Optional.empty();
    }
    UUID id = UUID.randomUUID();
    jdbc.update("""
        INSERT INTO llm.evaluator_base_guide_versions (id, organization_id, version, source, body, content_hash,
          reason, created_by, reverted_from, floor_changed)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
        """, id, version.organizationId(), current + 1, version.source().name(), version.text(),
        BaseGuideHash.of(version.text()), version.reason(), version.author(), version.revertedFrom(),
        version.floorChanged());
    return find(version.organizationId(), current + 1);
  }

  /** {@inheritDoc} */
  @Override
  public Optional<BaseGuideVersion> frozenFor(UUID runId) {
    return jdbc.query("SELECT v.id, v.organization_id, v.version, v.source, v.body, v.content_hash, v.reason,"
        + " v.created_by, v.reverted_from, v.floor_changed, v.created_at"
        + " FROM llm.calibration_base_guides f JOIN llm.evaluator_base_guide_versions v ON v.id = f.guide_version_id"
        + " WHERE f.calibration_run_id = ?", MAPPER, runId).stream().findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public boolean governs(UUID courseId, UUID runId) {
    return GoverningCalibrationQuery.find(jdbc, null, courseId)
        .map(governing -> governing.runId().equals(runId)).orElse(false);
  }

  /** {@inheritDoc} */
  @Override
  public void freeze(UUID runId, BaseGuideVersion version) {
    jdbc.update("""
        INSERT INTO llm.calibration_base_guides (calibration_run_id, organization_id, guide_version_id, version,
          content_hash)
        VALUES (?, ?, ?, ?, ?) ON CONFLICT (calibration_run_id) DO NOTHING
        """, runId, version.organizationId(), version.id(), version.number(), version.contentHash());
  }

  private static BaseGuideVersion map(ResultSet rs) throws SQLException {
    int reverted = rs.getInt("reverted_from");
    Integer revertedFrom = rs.wasNull() ? null : reverted;
    return new BaseGuideVersion(rs.getObject("id", UUID.class), rs.getObject("organization_id", UUID.class),
        rs.getInt("version"), BaseGuideSource.valueOf(rs.getString("source")), rs.getString("body"),
        rs.getString("content_hash"), rs.getString("reason"), rs.getObject("created_by", UUID.class), revertedFrom,
        rs.getBoolean("floor_changed"), rs.getTimestamp("created_at").toInstant());
  }
}
