package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.domain.requiredresource.RequiredResource;
import java.sql.ResultSet;
import java.sql.SQLException;
import org.springframework.jdbc.core.RowMapper;

/** Maps the ID-only required-resource projection. */
@SuppressWarnings({"PMD.AtLeastOneConstructor", "PMD.UnnecessaryConstructor",
    "PMD.UncommentedEmptyConstructor"})
public final class RequiredResourceRowMapper implements RowMapper<RequiredResource> {
  @Override
  public RequiredResource mapRow(ResultSet rs, int rowNum) throws SQLException {
    return new RequiredResource(
        rs.getObject("resource_id", java.util.UUID.class),
        RequiredResource.ResourceType.valueOf(rs.getString("resource_type")),
        rs.getObject("external_resource_id", java.util.UUID.class),
        rs.getObject("course_cohort_id", java.util.UUID.class),
        rs.getBoolean("source_active"),
        rs.getBoolean("requires_calibration"),
        rs.getLong("source_version"),
        rs.getObject("last_source_event_id", java.util.UUID.class),
        rs.getTimestamp("registered_at").toInstant(),
        rs.getTimestamp("updated_at").toInstant(),
        timestamp(rs, "deactivated_at"),
        timestamp(rs, "reactivated_at"));
  }

  private static java.time.Instant timestamp(ResultSet rs, String column) throws SQLException {
    java.sql.Timestamp value = rs.getTimestamp(column);
    return value == null ? null : value.toInstant();
  }
}
