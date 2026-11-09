package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.assistant;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.AssistantRegistryPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.Assistance;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** JDBC registry of assistant quotas, turns, steps and tool calls, scoped to the caller's organization. */
@SuppressWarnings("PMD.CommentSize")
@Repository
public class JdbcAssistantRegistry implements AssistantRegistryPort {
  /** How long a turn stays open for follow-up steps (tool results), in minutes. */
  private static final int TURN_WINDOW_MINUTES = 30;

  /** Database access. */
  private final JdbcTemplate jdbc;
  /** Organization of the caller. */
  private final OrganizationScopeContext organizations;

  /** @param jdbcParam database access
   * @param organizationsParam organization of the caller */
  public JdbcAssistantRegistry(JdbcTemplate jdbcParam, OrganizationScopeContext organizationsParam) {
    this.jdbc = jdbcParam;
    this.organizations = organizationsParam;
  }

  private UUID organization() {
    return organizations.organizationId()
        .orElseThrow(() -> new IllegalStateException("The assistant registry needs an organization"));
  }

  /** Counts one step against the daily cap, atomically. */
  @Override
  @Transactional
  public boolean tryConsume(UUID learnerId, Assistance assistance, LocalDate day, int cap) {
    UUID organization = organization();
    jdbc.update("INSERT INTO llm.assistant_usage_daily (organization_id, learner_id, assistance, usage_day, steps)"
        + " VALUES (?, ?, ?, ?, 0) ON CONFLICT DO NOTHING", organization, learnerId, assistance.name(), day);
    return jdbc.update("UPDATE llm.assistant_usage_daily SET steps = steps + 1 WHERE organization_id = ?"
        + " AND learner_id = ? AND assistance = ? AND usage_day = ? AND steps < ?",
        organization, learnerId, assistance.name(), day, cap) == 1;
  }

  /** Gives back a counted step that did not run. */
  @Override
  public void release(UUID learnerId, Assistance assistance, LocalDate day) {
    jdbc.update("UPDATE llm.assistant_usage_daily SET steps = steps - 1 WHERE organization_id = ?"
        + " AND learner_id = ? AND assistance = ? AND usage_day = ? AND steps > 0",
        organization(), learnerId, assistance.name(), day);
  }

  /** Finds the open turn of the attempt or starts a new one. */
  @Override
  @Transactional
  public UUID turnFor(TurnOwner owner, boolean startsNewTurn) {
    UUID organization = organization();
    if (!startsNewTurn) {
      List<UUID> open = jdbc.queryForList("SELECT id FROM llm.assistant_turn WHERE organization_id = ?"
          + " AND attempt_id = ? AND learner_id = ? AND assistance = ? AND created_at > ?"
          + " ORDER BY created_at DESC LIMIT 1", UUID.class, organization, owner.attemptId(), owner.learnerId(),
          owner.assistance().name(), OffsetDateTime.now().minusMinutes(TURN_WINDOW_MINUTES));
      if (!open.isEmpty()) {
        return open.get(0);
      }
    }
    UUID id = UUID.randomUUID();
    jdbc.update("INSERT INTO llm.assistant_turn (id, organization_id, attempt_id, learner_id, course_cohort_id,"
        + " assistance) VALUES (?, ?, ?, ?, ?, ?)", id, organization, owner.attemptId(), owner.learnerId(),
        owner.courseCohortId(), owner.assistance().name());
    return id;
  }

  /** Records that a step started. */
  @Override
  public void stepStarted(UUID turnId, StepStart start) {
    jdbc.update("INSERT INTO llm.assistant_step (id, organization_id, turn_id, idempotency_key, status,"
        + " request_hash, request_bytes) VALUES (?, ?, ?, ?, 'RUNNING', ?, ?)", start.stepId(), organization(),
        turnId, start.idempotencyKey(), start.requestHash(), start.requestBytes());
  }

  /** Records how a step ended, with its tool calls by hash. */
  @Override
  @Transactional
  public void stepEnded(UUID stepId, StepEnd end) {
    UUID organization = organization();
    var usage = end.usage();
    jdbc.update("UPDATE llm.assistant_step SET status = ?, intent_label = ?, finish_reason = ?, response_hash = ?,"
        + " response_bytes = ?, code_blocks = ?, prompt_tokens = ?, completion_tokens = ?, cached_tokens = ?,"
        + " latency_ms = ?, provider = ?, model = ?, prompt_version = ? WHERE id = ? AND organization_id = ?",
        end.status(), end.intentLabel(), end.finishReason(), end.responseHash(), end.responseBytes(),
        end.codeBlocks(), usage.promptTokens(), usage.completionTokens(), usage.cachedTokens(), usage.latencyMs(),
        usage.provider(), usage.model(), end.promptVersion(), stepId, organization);
    for (ToolCallRow call : end.toolCalls()) {
      jdbc.update("INSERT INTO llm.assistant_tool_call (id, organization_id, step_id, call_id, tool_name,"
          + " arguments_hash, arguments_bytes) VALUES (?, ?, ?, ?, ?, ?, ?)", UUID.randomUUID(), organization,
          stepId, call.callId(), call.toolName(), call.argumentsHash(), call.argumentsBytes());
    }
  }
}
