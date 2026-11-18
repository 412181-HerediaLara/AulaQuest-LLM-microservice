package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationHierarchyPort;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CourseBaseline;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** JDBC adapter de la baseline del curso y su foto determinista. */
@Repository
public class CalibrationHierarchyRepository implements CalibrationHierarchyPort {
  /** JDBC access. */
  private final JdbcTemplate jdbcTemplate;
  /** JSON serialization. */
  private final ObjectMapper objectMapper;

  /** @param jdbcParam JDBC access
   * @param objectMapperParam JSON serialization */
  public CalibrationHierarchyRepository(JdbcTemplate jdbcParam, ObjectMapper objectMapperParam) {
    this.jdbcTemplate = jdbcParam;
    this.objectMapper = objectMapperParam;
  }

  /** @param baseline baseline to persist
   * @param caller authenticated actor
   * @return baseline persisted (or the pre-existing one for the same course/run) */
  @Override
  @Transactional
  public CourseBaseline saveBaseline(CourseBaseline baseline, CallerIdentity caller) {
    UUID actor = requireActor(caller);
    String snapshot = serializeBaseline(baseline);
    String profileHash = hash(snapshot);
    jdbcTemplate.update(
        "insert into llm.calibration_course_baselines(baseline_id,course_id,"
            + "calibration_run_id,rubric_version_id,golden_set_version_id,profile_hash,"
            + "snapshot,created_by_user_id) values(?,?,?,?,?,?,?::jsonb,?)"
            + " on conflict (course_id,calibration_run_id) do nothing",
        baseline.id(), baseline.courseId(), baseline.calibrationRunId(),
        baseline.rubricVersionId(), baseline.goldenSetVersionId(), profileHash, snapshot,
        actor);
    return findBaseline(baseline.courseId(), baseline.calibrationRunId())
        .orElseGet(() -> new CourseBaseline(baseline.id(), baseline.courseId(),
            baseline.calibrationRunId(), baseline.rubricVersionId(),
            baseline.goldenSetVersionId(), profileHash));
  }

  private String serializeBaseline(CourseBaseline baseline) {
    ObjectNode snapshot = objectMapper.createObjectNode();
    snapshot.put("calibrationRunId", baseline.calibrationRunId().toString());
    snapshot.put("courseId", baseline.courseId().toString());
    snapshot.put("goldenSetVersionId", baseline.goldenSetVersionId().toString());
    snapshot.put("rubricVersionId", baseline.rubricVersionId().toString());
    try {
      return objectMapper.writeValueAsString(snapshot);
    } catch (JsonProcessingException exception) {
      throw new IllegalStateException("CALIBRATION_BASELINE_SERIALIZATION_FAILED", exception);
    }
  }

  private String hash(String snapshot) {
    try {
      byte[] digest = MessageDigest.getInstance("SHA-256")
          .digest(snapshot.getBytes(StandardCharsets.UTF_8));
      return HexFormat.of().formatHex(digest);
    } catch (NoSuchAlgorithmException exception) {
      throw new IllegalStateException("CALIBRATION_BASELINE_HASH_FAILED", exception);
    }
  }

  /** @param courseId course partition @param runId run identifier @return baseline */
  @Override
  public Optional<CourseBaseline> findBaseline(UUID courseId, UUID runId) {
    return jdbcTemplate.query(
            "select baseline_id,course_id,calibration_run_id,rubric_version_id,"
                + "golden_set_version_id,profile_hash from llm.calibration_course_baselines "
                + "where course_id=? and calibration_run_id=?",
            (rs, row) -> new CourseBaseline(rs.getObject("baseline_id", UUID.class),
                rs.getObject("course_id", UUID.class), rs.getObject("calibration_run_id", UUID.class),
                rs.getObject("rubric_version_id", UUID.class),
                rs.getObject("golden_set_version_id", UUID.class),
                trim(rs.getString("profile_hash"))),
            courseId, runId)
        .stream().findFirst();
  }

  private UUID requireActor(CallerIdentity caller) {
    if (caller == null || caller.delegatedUserId() == null) {
      throw CatalogCodes.calibrationConflict(CatalogCodes.CALIBRATION_CALLER_NOT_FOUND, Map.of());
    }
    return caller.delegatedUserId();
  }

  private String trim(String value) {
    return value == null ? null : value.trim();
  }
}
