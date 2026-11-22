package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluatorRulesPort;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Course-scoped read adapter for immutable teacher rules. */
@Repository
public class TeacherMemoryReadAdapter implements CourseEvaluatorRulesPort {
  /** SQL executor. */
  private final JdbcTemplate jdbc;

  /** @param jdbcParam SQL executor */
  public TeacherMemoryReadAdapter(JdbcTemplate jdbcParam) {
    this.jdbc = jdbcParam;
  }

  /** {@inheritDoc} */
  @Override
  public List<FrozenRule> frozenRulesFor(UUID calibrationRunId, UUID courseId) {
    return jdbc.query("""
        SELECT m.rule_id, m.dimension, m.criterion
        FROM llm.calibration_teacher_rule_sets s
        JOIN llm.calibration_runs r ON r.id = s.calibration_run_id AND r.course_id = s.course_cohort_id
          AND r.organization_id = s.organization_id
        JOIN llm.teacher_rule_set_members m ON m.organization_id = s.organization_id
          AND m.course_cohort_id = s.course_cohort_id AND m.version = s.version
        WHERE s.calibration_run_id = ? AND s.course_cohort_id = ?
        ORDER BY m.rule_id
        """, (rs, row) -> new FrozenRule(rs.getObject("rule_id", UUID.class),
            rs.getString("dimension"), rs.getString("criterion")), calibrationRunId, courseId);
  }

  /** {@inheritDoc} */
  @Override
  public List<FrozenRule> currentRulesFor(UUID courseId) {
    return jdbc.query("""
        SELECT m.rule_id, m.dimension, m.criterion
        FROM llm.teacher_rule_set_members m
        WHERE m.course_cohort_id = ?
          AND m.version = (SELECT max(s.version) FROM llm.teacher_rule_sets s
                           WHERE s.course_cohort_id = m.course_cohort_id
                             AND s.organization_id = m.organization_id)
        ORDER BY m.rule_id
        """, (rs, row) -> new FrozenRule(rs.getObject("rule_id", UUID.class),
            rs.getString("dimension"), rs.getString("criterion")), courseId);
  }

  /** {@inheritDoc} */
  @Override
  public Set<UUID> newRuleIds(UUID calibrationRunId, UUID courseId) {
    return new java.util.HashSet<>(jdbc.queryForList("""
        SELECT t.id
        FROM llm.calibration_teacher_rule_sets s
        JOIN llm.teacher_evaluator_rules t ON t.organization_id = s.organization_id
          AND t.course_cohort_id = s.course_cohort_id AND t.entered_version = s.version
        WHERE s.calibration_run_id = ? AND s.course_cohort_id = ?
        """, UUID.class, calibrationRunId, courseId));
  }

  /** {@inheritDoc} */
  @Override
  public void snapshotForRun(UUID organizationId, UUID courseId, UUID calibrationRunId) {
    jdbc.queryForObject("SELECT pg_advisory_xact_lock(hashtextextended(?, 0)) IS NULL", Boolean.class,
        organizationId + ":" + courseId);
    jdbc.update("""
        INSERT INTO llm.teacher_rule_sets (organization_id, course_cohort_id, version, created_by)
        SELECT r.organization_id, r.course_id, 0, r.created_by_user_id FROM llm.calibration_runs r
        WHERE r.id = ? AND r.course_id = ? AND r.organization_id = ?
        ON CONFLICT (organization_id, course_cohort_id, version) DO NOTHING
        """, calibrationRunId, courseId, organizationId);
    jdbc.update("""
        INSERT INTO llm.calibration_teacher_rule_sets (calibration_run_id, organization_id, course_cohort_id, version)
        SELECT r.id, s.organization_id, s.course_cohort_id, max(s.version)
        FROM llm.calibration_runs r JOIN llm.teacher_rule_sets s ON s.course_cohort_id = r.course_id
          AND s.organization_id = r.organization_id
        WHERE r.id = ? AND r.course_id = ? AND s.organization_id = ?
        GROUP BY r.id, s.organization_id, s.course_cohort_id
        ON CONFLICT (calibration_run_id) DO NOTHING
        """, calibrationRunId, courseId, organizationId);
  }

  /** {@inheritDoc} */
  @Override
  public boolean isGoverningOutdated(UUID calibrationRunId, UUID courseId) {
    boolean governs = GoverningCalibrationQuery.find(jdbc, null, courseId)
        .map(governing -> governing.runId().equals(calibrationRunId)).orElse(false);
    if (!governs) {
      return false;
    }
    Boolean outdated = jdbc.queryForObject("""
        SELECT COALESCE((SELECT max(s.version) FROM llm.teacher_rule_sets s
                         JOIN llm.calibration_runs r ON (r.organization_id = s.organization_id OR r.organization_id IS NULL)
                         WHERE s.course_cohort_id = ? AND r.id = ?), 0)
          > COALESCE((SELECT version FROM llm.calibration_teacher_rule_sets
                      WHERE calibration_run_id = ? AND course_cohort_id = ?), 0)
        """, Boolean.class, courseId, calibrationRunId, calibrationRunId, courseId);
    return Boolean.TRUE.equals(outdated);
  }
}
