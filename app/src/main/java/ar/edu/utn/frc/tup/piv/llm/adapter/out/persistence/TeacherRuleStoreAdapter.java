package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.CourseEvaluatorRulesPort.FrozenRule;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.TeacherRuleStore;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** JDBC persistence for teacher rule proposals and their frozen versions. */
@Repository
public class TeacherRuleStoreAdapter implements TeacherRuleStore {
  /** Decision to reject a proposal. */
  private static final String REJECT = "REJECT";
  /** Decision to retire an approved rule. */
  private static final String RETIRE = "RETIRE";
  /** SQL access. */
  private final JdbcTemplate jdbc;
  /** JSON parser. */
  private final ObjectMapper mapper;

  /** @param jdbcParam SQL access
   * @param mapperParam JSON parser */
  public TeacherRuleStoreAdapter(JdbcTemplate jdbcParam, ObjectMapper mapperParam) {
    jdbc = jdbcParam;
    mapper = mapperParam;
  }

  /** {@inheritDoc} */
  @Override
  public Optional<SourceCase> sourceCase(UUID organization, UUID course, UUID attempt) {
    return jdbc.query("""
        SELECT t.transcript::text,
          COALESCE((SELECT jsonb_object_agg(x->>'key', (x->>'score')::integer)
                    FROM jsonb_array_elements(c.new_dimensions) x),
                   (SELECT jsonb_object_agg(p.dimension_key, p.score)
                    FROM llm.published_evaluation_dimensions p WHERE p.evaluation_id = d.evaluation_id))::text scores,
          (SELECT jsonb_object_agg(p.dimension_key, p.score) FROM llm.published_evaluation_dimensions p
           WHERE p.evaluation_id = d.evaluation_id)::text original_scores
        FROM llm.evaluation_doubts d
        JOIN llm.published_evaluation_transcripts t ON t.evaluation_id = d.evaluation_id
        LEFT JOIN llm.evaluation_corrections c ON c.id = d.correction_id
        WHERE d.organization_id = ? AND d.course_cohort_id = ? AND d.attempt_id = ?
          AND d.state IN ('CONFIRMED', 'CORRECTED')
        """, (rs, row) -> source(rs.getString("transcript"), rs.getString("scores"), rs.getString("original_scores")),
        organization, course, attempt).stream().findFirst();
  }

  private SourceCase source(String transcript, String scores, String originalScores) {
    try {
      Map<String, Integer> parsed = mapper.readValue(scores, new TypeReference<>() { });
      return new SourceCase(mapper.readTree(transcript), parsed,
          mapper.readValue(originalScores, new TypeReference<>() { }));
    } catch (JsonProcessingException exception) {
      throw invalidSource(exception);
    }
  }

  private IllegalStateException invalidSource(Exception exception) {
    var safe = new IllegalStateException("Invalid source case");
    safe.setStackTrace(exception.getStackTrace());
    return safe;
  }

  /** {@inheritDoc} */
  @Override
  public List<FrozenRule> approvedRules(UUID organization, UUID course) {
    return jdbc.query("""
        SELECT id, dimension, criterion FROM llm.teacher_evaluator_rules
        WHERE organization_id = ? AND course_cohort_id = ? AND state = 'APPROVED' ORDER BY id
        """, (rs, row) -> new FrozenRule(rs.getObject("id", UUID.class), rs.getString("dimension"),
            rs.getString("criterion")), organization, course);
  }

  /** {@inheritDoc} */
  @Override
  public List<Rule> list(UUID organization, UUID course) {
    return jdbc.query("""
        SELECT id, origin_attempt_id, criterion, dimension, state, approved_by, entered_version
        FROM llm.teacher_evaluator_rules WHERE organization_id = ? AND course_cohort_id = ? ORDER BY created_at, id
        """, (rs, row) -> new Rule(rs.getObject("id", UUID.class), rs.getObject("origin_attempt_id", UUID.class),
            rs.getString("criterion"), rs.getString("dimension"), rs.getString("state"),
            rs.getObject("approved_by", UUID.class), rs.getObject("entered_version", Long.class),
            conflicts(organization, course, rs.getObject("id", UUID.class))), organization, course);
  }

  private List<FrozenRule> conflicts(UUID organization, UUID course, UUID proposal) {
    return jdbc.query("""
        SELECT r.id, r.dimension, r.criterion FROM llm.teacher_rule_conflicts c
        JOIN llm.teacher_evaluator_rules r ON r.id = c.approved_rule_id
        WHERE c.proposal_id = ? AND r.organization_id = ? AND r.course_cohort_id = ? AND r.state = 'APPROVED'
        ORDER BY r.id
        """, (rs, row) -> new FrozenRule(rs.getObject("id", UUID.class), rs.getString("dimension"),
            rs.getString("criterion")), proposal, organization, course);
  }

  /** {@inheritDoc} */
  @Override
  public Rule saveProposal(UUID organization, UUID course, Rule proposal) {
    jdbc.update("""
        INSERT INTO llm.teacher_evaluator_rules
          (id, organization_id, course_cohort_id, origin_attempt_id, criterion, dimension, state, proposed_by)
        VALUES (?, ?, ?, ?, ?, ?, 'PROPOSED', 'SYSTEM')
        """, proposal.id(), organization, course, proposal.attemptId(), proposal.criterion(), proposal.dimension());
    for (FrozenRule conflict : proposal.conflicts()) {
      jdbc.update("INSERT INTO llm.teacher_rule_conflicts"
          + " (proposal_id, approved_rule_id, organization_id, course_cohort_id) VALUES (?, ?, ?, ?)",
          proposal.id(), conflict.id(), organization, course);
    }
    return proposal;
  }

  /** {@inheritDoc} */
  @Override
  public void lock(UUID organization, UUID course) {
    jdbc.queryForObject("SELECT pg_advisory_xact_lock(hashtextextended(?, 0)) IS NULL", Boolean.class,
        organization + ":" + course);
  }

  /** {@inheritDoc} */
  @Override
  public Optional<Rule> find(UUID organization, UUID course, UUID rule) {
    return list(organization, course).stream().filter(item -> item.id().equals(rule)).findFirst();
  }

  /** {@inheritDoc} */
  @Override
  public long version(UUID organization, UUID course) {
    Long version = jdbc.queryForObject("""
        SELECT COALESCE(max(version), 0) FROM llm.teacher_rule_sets
        WHERE organization_id = ? AND course_cohort_id = ?
        """, Long.class, organization, course);
    return version == null ? 0 : version;
  }

  /** {@inheritDoc} */
  @Override
  public Decision decide(UUID organization, UUID course, Rule rule, DecisionCommand command) {
    long current = version(organization, course);
    if (REJECT.equals(command.action())) {
      jdbc.update("UPDATE llm.teacher_evaluator_rules SET state = 'REJECTED' WHERE id = ?", rule.id());
      return new Decision(find(organization, course, rule.id()).orElseThrow(), current, false);
    }
    long next = current + 1;
    jdbc.update("INSERT INTO llm.teacher_rule_sets (organization_id, course_cohort_id, version, created_by)"
        + " VALUES (?, ?, ?, ?)", organization, course, next, command.actor());
    for (UUID id : command.retire()) {
      jdbc.update("UPDATE llm.teacher_evaluator_rules SET state = 'RETIRED'"
          + " WHERE id = ? AND organization_id = ? AND course_cohort_id = ? AND state = 'APPROVED'",
          id, organization, course);
    }
    if (RETIRE.equals(command.action())) {
      jdbc.update("UPDATE llm.teacher_evaluator_rules SET state = 'RETIRED' WHERE id = ?", rule.id());
    } else {
      jdbc.update("UPDATE llm.teacher_evaluator_rules SET state = 'APPROVED', criterion = ?,"
          + " approved_by = ?, entered_version = ? WHERE id = ?", command.criterion(), command.actor(), next, rule.id());
    }
    jdbc.update("""
        INSERT INTO llm.teacher_rule_set_members (organization_id, course_cohort_id, version, rule_id, criterion, dimension)
        SELECT organization_id, course_cohort_id, ?, id, criterion, dimension FROM llm.teacher_evaluator_rules
        WHERE organization_id = ? AND course_cohort_id = ? AND state = 'APPROVED'
        """, next, organization, course);
    return new Decision(find(organization, course, rule.id()).orElseThrow(), next, true);
  }
}
