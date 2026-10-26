package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.CalibrationHierarchyPort;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationDimensionOverride;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CalibrationSkillOverlay;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.ChallengeOverlay;
import ar.edu.utn.frc.tup.piv.llm.domain.calibration.CourseBaseline;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.DecimalNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** JDBC adapter for the V51 hierarchy and its deterministic baseline snapshot. */
@Repository
public class CalibrationHierarchyRepository implements CalibrationHierarchyPort {
  /** Revision assigned to the first overlay write. */
  private static final long INITIAL_OVERLAY_REVISION = 1L;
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

  /** @param overlay overlay to persist
   * @param caller authenticated actor
   * @return overlay */
  @Override
  @Transactional
  public ChallengeOverlay saveOverlay(ChallengeOverlay overlay, CallerIdentity caller) {
    UUID actor = requireActor(caller);
    if (overlay.revision() == INITIAL_OVERLAY_REVISION) {
      String scopeKey = overlay.courseId() + ":" + overlay.challengeId();
      jdbcTemplate.query("select pg_advisory_xact_lock(hashtextextended(?, 0))",
          (org.springframework.jdbc.core.RowCallbackHandler) resultSet -> { }, scopeKey);
      Optional<ChallengeOverlay> first = findOverlay(overlay.courseId(), overlay.challengeId());
      if (first.isPresent()) {
        return first.get();
      }
    }
    String payload = serializeDimensions(overlay.dimensions());
    int updated = jdbcTemplate.update(
        "update llm.challenge_calibration_overlays set baseline_id=?,state=?,revision=?,"
            + "overlay=?::jsonb,golden_set_mode=?,golden_set_version_id=coalesce(?,golden_set_version_id),"
            + "updated_by_user_id=?,updated_at=now() "
            + "where overlay_id=? and course_id=? and challenge_id=? and revision=?",
        overlay.baselineId(), overlay.state(), overlay.revision(), payload, overlay.goldenSetMode(),
        overlay.goldenSetVersionId(), actor, overlay.id(), overlay.courseId(), overlay.challengeId(),
        overlay.revision() - 1);
    if (updated == 0) {
      Boolean overlayExists = jdbcTemplate.queryForObject(
          "select exists(select 1 from llm.challenge_calibration_overlays where overlay_id=?)",
          Boolean.class, overlay.id());
      if (Boolean.TRUE.equals(overlayExists)) {
        throw CatalogCodes.calibrationConflict(
            CatalogCodes.CALIBRATION_OVERLAY_REVISION_CONFLICT,
            Map.of("overlayId", overlay.id(), "revision", overlay.revision()));
      }
      int inserted = jdbcTemplate.update(
          "insert into llm.challenge_calibration_overlays(overlay_id,course_id,challenge_id,"
              + "baseline_id,state,revision,overlay,golden_set_mode,golden_set_version_id,"
              + "created_by_user_id,updated_by_user_id) select ?,?,?,?,?,?,?::jsonb,?,"
              + "coalesce(?,golden_set_version_id),?,? from llm.calibration_course_baselines "
              + "where baseline_id=? and course_id=?",
          overlay.id(), overlay.courseId(), overlay.challengeId(), overlay.baselineId(),
          overlay.state(), overlay.revision(), payload, overlay.goldenSetMode(),
          overlay.goldenSetVersionId(), actor, actor, overlay.baselineId(), overlay.courseId());
      if (inserted == 0) {
        throw CatalogCodes.calibrationConflict(
            CatalogCodes.CALIBRATION_BASELINE_NOT_FOUND,
            Map.of("baselineId", overlay.baselineId(), "courseId", overlay.courseId()));
      }
    }
    jdbcTemplate.update("delete from llm.challenge_calibration_overlay_skills where overlay_id=?",
        overlay.id());
    for (int order = 0; order < overlay.skills().size(); order++) {
      CalibrationSkillOverlay skill = overlay.skills().get(order);
      jdbcTemplate.update(
          "insert into llm.challenge_calibration_overlay_skills(overlay_id,skill_version_id,"
              + "action,replaces_skill_version_id,execution_order) values (?,?,?,?,?)",
          overlay.id(), skill.skillVersionId(), skill.action(), skill.replacesSkillVersionId(), order);
    }
    return overlay;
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

  /** @param courseId course @param challengeId challenge @return overlay */
  @Override
  public Optional<ChallengeOverlay> findOverlay(UUID courseId, UUID challengeId) {
    return jdbcTemplate.query(
            "select overlay_id,course_id,challenge_id,baseline_id,state,revision,golden_set_mode,overlay,"
                + "golden_set_version_id from llm.challenge_calibration_overlays where course_id=? and challenge_id=? "
                + "order by revision desc limit 1",
            (rs, row) -> new ChallengeOverlay(rs.getObject("overlay_id", UUID.class),
                rs.getObject("course_id", UUID.class), rs.getObject("challenge_id", UUID.class),
                rs.getObject("baseline_id", UUID.class), rs.getString("state"),
                rs.getLong("revision"), rs.getString("golden_set_mode"),
                readSkills(rs.getObject("overlay_id", UUID.class)),
                readDimensions(rs.getString("overlay")),
                rs.getObject("golden_set_version_id", UUID.class)),
            courseId, challengeId)
        .stream().findFirst();
  }

  /** @param courseId course partition @param goldenSetVersionId version to check
   * @return whether the version is published and belongs to the course */
  @Override
  public boolean isPublishedCourseGoldenSet(UUID courseId, UUID goldenSetVersionId) {
    return Boolean.TRUE.equals(jdbcTemplate.queryForObject(
        "select exists(select 1 from llm.golden_set_versions v join llm.golden_set_families f"
            + " on f.id=v.family_id where v.id=? and v.state='PUBLISHED' and f.course_id=?"
            + " and f.deleted_at is null)",
        Boolean.class, goldenSetVersionId, courseId));
  }

  /** @param courseId course partition @param baselineId course baseline
   * @return the Golden Set version of that baseline */
  @Override
  public Optional<UUID> findBaselineGoldenSet(UUID courseId, UUID baselineId) {
    return jdbcTemplate.query(
            "select golden_set_version_id from llm.calibration_course_baselines"
                + " where baseline_id=? and course_id=?",
            (rs, row) -> rs.getObject("golden_set_version_id", UUID.class), baselineId, courseId)
        .stream().findFirst();
  }

  private UUID requireActor(CallerIdentity caller) {
    if (caller == null || caller.delegatedUserId() == null) {
      throw CatalogCodes.calibrationConflict(CatalogCodes.CALIBRATION_CALLER_NOT_FOUND, Map.of());
    }
    return caller.delegatedUserId();
  }

  private String serializeDimensions(List<CalibrationDimensionOverride> dimensions) {
    ObjectNode root = objectMapper.createObjectNode();
    ArrayNode values = root.putArray("dimensions");
    dimensions.stream().sorted(Comparator.comparing(CalibrationDimensionOverride::key))
        .forEach(dimension -> {
          ObjectNode value = values.addObject();
          value.put("key", dimension.key());
          value.set("weight", DecimalNode.valueOf(dimension.weight()));
        });
    try {
      return objectMapper.writeValueAsString(root);
    } catch (JsonProcessingException exception) {
      throw new IllegalStateException("CALIBRATION_OVERLAY_SERIALIZATION_FAILED", exception);
    }
  }

  private List<CalibrationSkillOverlay> readSkills(UUID overlayId) {
    return jdbcTemplate.query(
        "select skill_version_id,action,replaces_skill_version_id from "
            + "llm.challenge_calibration_overlay_skills where overlay_id=? order by execution_order",
        (rs, row) -> new CalibrationSkillOverlay(rs.getObject("skill_version_id", UUID.class),
            rs.getString("action"), rs.getObject("replaces_skill_version_id", UUID.class)), overlayId);
  }

  private List<CalibrationDimensionOverride> readDimensions(String payload) {
    try {
      var exactMapper = objectMapper.copy()
          .setNodeFactory(JsonNodeFactory.withExactBigDecimals(true));
      var dimensions = exactMapper.readTree(payload).path("dimensions");
      var result = new java.util.ArrayList<CalibrationDimensionOverride>();
      dimensions.forEach(value -> result.add(new CalibrationDimensionOverride(
          value.path("key").asText(), value.path("weight").decimalValue())));
      return result;
    } catch (JsonProcessingException exception) {
      throw new IllegalStateException("CALIBRATION_OVERLAY_DESERIALIZATION_FAILED", exception);
    }
  }

  private String trim(String value) {
    return value == null ? null : value.trim();
  }
}
