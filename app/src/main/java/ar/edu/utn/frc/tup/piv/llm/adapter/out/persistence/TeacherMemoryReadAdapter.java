package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluatorRulesPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationCandidatesPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.EvaluatorTranscriptScreen;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.EvaluatorTranscriptBudget;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Course-scoped read adapter for immutable rules and resolved case references. */
@Repository
public class TeacherMemoryReadAdapter implements CourseEvaluatorRulesPort, VerificationCandidatesPort {
  /** SQL executor. */
  private final JdbcTemplate jdbc;
  /** Decoder for per-dimension reference scores. */
  private final ObjectMapper mapper;

  /** Maximum transcript size sent to the evaluator. */
  private final int transcriptLimit;

  /**
   * @param jdbcParam SQL executor
   * @param mapperParam JSON decoder
   * @param transcriptLimitParam evaluator transcript budget
   */
  public TeacherMemoryReadAdapter(JdbcTemplate jdbcParam, ObjectMapper mapperParam,
      @Value("${llm.evaluation.transcript.max-chars:60000}") int transcriptLimitParam) {
    this.jdbc = jdbcParam;
    this.mapper = mapperParam;
    this.transcriptLimit = transcriptLimitParam;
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
  public Set<UUID> newRuleOriginCases(UUID calibrationRunId, UUID courseId) {
    return new java.util.HashSet<>(jdbc.queryForList("""
        SELECT DISTINCT c.id
        FROM llm.calibration_teacher_rule_sets s
        JOIN llm.calibration_runs r ON r.id = s.calibration_run_id AND r.course_id = s.course_cohort_id
        JOIN llm.teacher_evaluator_rules t ON t.organization_id = s.organization_id
          AND t.course_cohort_id = s.course_cohort_id AND t.entered_version = s.version
          AND t.state = 'APPROVED'
        JOIN llm.golden_set_cases c ON c.golden_set_version_id = r.golden_set_version_id
          AND c.safe_metadata ->> 'verification_attempt_id' = t.origin_attempt_id::text
        WHERE s.calibration_run_id = ? AND s.course_cohort_id = ?
        """, UUID.class, calibrationRunId, courseId));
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

  /** {@inheritDoc} */
  @Override
  public boolean recordResolved(UUID organizationId, UUID courseId, UUID attemptId) {
    return jdbc.update("""
        INSERT INTO llm.resolved_verification_candidates
          (attempt_id, organization_id, course_cohort_id, evaluation_id, reference_scores,
           state, resolved_at, resolved_by)
        SELECT d.attempt_id, d.organization_id, d.course_cohort_id, d.evaluation_id,
          COALESCE((SELECT jsonb_object_agg(x->>'key', (x->>'score')::integer)
                    FROM jsonb_array_elements(c.new_dimensions) x),
                   (SELECT jsonb_object_agg(p.dimension_key, p.score)
                    FROM llm.published_evaluation_dimensions p WHERE p.evaluation_id = d.evaluation_id)),
          CASE WHEN t.evaluation_id IS NULL THEN 'INVALID' ELSE 'CANDIDATE' END,
          d.resolved_at, d.resolved_by
        FROM llm.evaluation_doubts d
        LEFT JOIN llm.evaluation_corrections c ON c.id = d.correction_id
        LEFT JOIN llm.published_evaluation_transcripts t ON t.evaluation_id = d.evaluation_id
        WHERE d.organization_id = ? AND d.course_cohort_id = ? AND d.attempt_id = ?
          AND d.state IN ('CONFIRMED', 'CORRECTED')
        ON CONFLICT (attempt_id) DO NOTHING
        """, organizationId, courseId, attemptId) == 1;
  }

  /** {@inheritDoc} */
  @Override
  public Optional<JsonNode> sanitizedTranscript(UUID organizationId, UUID courseId, UUID attemptId) {
    return jdbc.query("""
        SELECT t.transcript::text FROM llm.resolved_verification_candidates c
        JOIN llm.published_evaluation_transcripts t ON t.evaluation_id = c.evaluation_id
        WHERE c.organization_id = ? AND c.course_cohort_id = ? AND c.attempt_id = ? AND c.state = 'CANDIDATE'
        """, (rs, row) -> sanitize(rs.getString("transcript")), organizationId, courseId, attemptId)
        .stream().findFirst();
  }

  private JsonNode sanitize(String source) {
    try {
      var sanitized = EvaluatorTranscriptScreen.screen(mapper.readTree(source), transcriptLimit).sanitized();
      return EvaluatorTranscriptBudget.apply(sanitized, transcriptLimit).transcript();
    } catch (JsonProcessingException exception) {
      throw invalidTranscript(exception);
    }
  }

  private IllegalStateException invalidTranscript(Exception exception) {
    var safe = new IllegalStateException("Invalid source transcript");
    safe.setStackTrace(exception.getStackTrace());
    return safe;
  }

  /** {@inheritDoc} */
  @Override
  public List<Candidate> forCourse(UUID organizationId, UUID courseId) {
    return jdbc.query("""
        SELECT c.attempt_id, c.evaluation_id, c.reference_scores::text, c.resolved_at,
          (c.state = 'CANDIDATE' AND t.evaluation_id IS NOT NULL) AS transcript_available
        FROM llm.resolved_verification_candidates c
        LEFT JOIN llm.published_evaluation_transcripts t ON t.evaluation_id = c.evaluation_id
        WHERE c.organization_id = ? AND c.course_cohort_id = ?
        ORDER BY c.resolved_at DESC, c.attempt_id
        """, (rs, row) -> new Candidate(rs.getObject("attempt_id", UUID.class),
            rs.getObject("evaluation_id", UUID.class), scores(rs.getString("reference_scores")),
            rs.getObject("resolved_at", OffsetDateTime.class).toInstant(),
            rs.getBoolean("transcript_available")), organizationId, courseId);
  }

  private Map<String, Integer> scores(String json) {
    try {
      return mapper.readValue(json, new TypeReference<>() { });
    } catch (JsonProcessingException exception) {
      throw new IllegalStateException("Invalid verification scores", exception);
    }
  }
}
