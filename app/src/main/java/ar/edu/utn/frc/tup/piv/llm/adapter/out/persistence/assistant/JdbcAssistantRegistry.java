package ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.assistant;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CatalogCodes;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AssistantRegistryPort;
import ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.Assistance;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** JDBC registry of assistant quotas, turns, steps and tool calls, scoped to
 * the caller's organization. */
@Repository
public class JdbcAssistantRegistry implements AssistantRegistryPort {
  /** How long a turn stays open for follow-up steps, in minutes. */
  private static final int TURN_WINDOW_MINUTES = 30;
  /** Finish reason of a step that waits for tool results. */
  private static final String TOOL_CALLS = "tool_calls";

  /** Database access. */
  private final JdbcTemplate jdbc;
  /** Organization of the caller. */
  private final OrganizationScopeContext organizations;
  /** Clock of the turn window. */
  private final Clock clock;

  /** @param jdbcParam database access
   * @param organizationsParam organization of the caller
   * @param clockParam clock of the turn window */
  public JdbcAssistantRegistry(JdbcTemplate jdbcParam, OrganizationScopeContext organizationsParam,
      Clock clockParam) {
    this.jdbc = jdbcParam;
    this.organizations = organizationsParam;
    this.clock = clockParam;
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

  /** Gives back a counted step that gave nothing. */
  @Override
  public void release(UUID learnerId, Assistance assistance, LocalDate day) {
    jdbc.update("UPDATE llm.assistant_usage_daily SET steps = steps - 1 WHERE organization_id = ?"
        + " AND learner_id = ? AND assistance = ? AND usage_day = ? AND steps > 0",
        organization(), learnerId, assistance.name(), day);
  }

  /** Adds up the tokens of the steps of the attempt and level, classifier included. */
  @Override
  public long usedTokens(UUID attemptId, Assistance assistance) {
    Long total = jdbc.queryForObject("SELECT COALESCE(SUM(COALESCE(s.prompt_tokens, 0)"
        + " + COALESCE(s.completion_tokens, 0) + COALESCE(s.classifier_prompt_tokens, 0)"
        + " + COALESCE(s.classifier_completion_tokens, 0)), 0) FROM llm.assistant_step s"
        + " JOIN llm.assistant_turn t ON t.id = s.turn_id AND t.organization_id = s.organization_id"
        + " WHERE t.organization_id = ? AND t.attempt_id = ? AND t.assistance = ?",
        Long.class, organization(), attemptId, assistance.name());
    return total == null ? 0L : total;
  }

  /** The latest recent turn of the owner ended its last step with tool calls. */
  @Override
  public boolean continuesOpenTurn(TurnOwner owner) {
    List<String> last = jdbc.queryForList("SELECT s.finish_reason FROM llm.assistant_step s"
        + " WHERE s.organization_id = ? AND s.turn_id = (SELECT t.id FROM llm.assistant_turn t"
        + " WHERE t.organization_id = ? AND t.attempt_id = ? AND t.learner_id = ? AND t.assistance = ?"
        + " AND t.created_at > ? ORDER BY t.created_at DESC LIMIT 1)"
        + " ORDER BY s.created_at DESC LIMIT 1", String.class, organization(), organization(),
        owner.attemptId(), owner.learnerId(), owner.assistance().name(),
        OffsetDateTime.now(clock).minusMinutes(TURN_WINDOW_MINUTES));
    return !last.isEmpty() && TOOL_CALLS.equals(last.get(0));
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
          owner.assistance().name(), OffsetDateTime.now(clock).minusMinutes(TURN_WINDOW_MINUTES));
      if (!open.isEmpty()) {
        return open.get(0);
      }
    }
    UUID id = UUID.randomUUID();
    jdbc.update("INSERT INTO llm.assistant_turn (id, organization_id, attempt_id, learner_id, course_cohort_id,"
        + " assistance, created_at) VALUES (?, ?, ?, ?, ?, ?, ?)", id, organization, owner.attemptId(),
        owner.learnerId(), owner.courseCohortId(), owner.assistance().name(), OffsetDateTime.now(clock));
    return id;
  }

  /** Records that a step started; the row of a FAILED step with the same key
   * is taken over by the retry, any other row of that key is a conflict. */
  @Override
  public void stepStarted(UUID turnId, StepStart start) {
    int written = jdbc.update("INSERT INTO llm.assistant_step AS s (id, organization_id, turn_id, idempotency_key,"
        + " status, request_hash, request_bytes) VALUES (?, ?, ?, ?, 'RUNNING', ?, ?)"
        + " ON CONFLICT (organization_id, idempotency_key) DO UPDATE SET id = EXCLUDED.id,"
        + " turn_id = EXCLUDED.turn_id, status = 'RUNNING', request_hash = EXCLUDED.request_hash,"
        + " request_bytes = EXCLUDED.request_bytes, intent_label = NULL, finish_reason = NULL,"
        + " response_hash = NULL, response_bytes = NULL, code_blocks = 0, prompt_tokens = NULL,"
        + " completion_tokens = NULL, cached_tokens = NULL, latency_ms = NULL, provider = NULL, model = NULL,"
        + " prompt_version = NULL, guard_action = NULL, created_at = now() WHERE s.status = 'FAILED'", start.stepId(),
        organization(), turnId, start.idempotencyKey(), start.requestHash(), start.requestBytes());
    if (written == 0) {
      throw new CodedException(CatalogCodes.LLM_REQUEST_IN_PROGRESS,
          "La Idempotency-Key ya corresponde a un paso del asistente");
    }
  }

  /** Opens or continues the turn and records the step in one transaction, so
   * a refused step leaves no turn behind. */
  @Override
  @Transactional
  public void startStep(TurnOwner owner, boolean startsNewTurn, StepStart start) {
    stepStarted(turnFor(owner, startsNewTurn), start);
  }

  /** Records how a step ended, with its tool calls by hash. */
  @Override
  @Transactional
  public void stepEnded(UUID stepId, StepEnd end) {
    UUID organization = organization();
    var usage = end.usage();
    jdbc.update("UPDATE llm.assistant_step SET status = ?, intent_label = ?, finish_reason = ?, response_hash = ?,"
        + " response_bytes = ?, code_blocks = ?, prompt_tokens = ?, completion_tokens = ?, cached_tokens = ?,"
        + " classifier_prompt_tokens = ?, classifier_completion_tokens = ?,"
        + " latency_ms = ?, provider = ?, model = ?, prompt_version = ?, guard_action = ?"
        + " WHERE id = ? AND organization_id = ?",
        end.status(), end.intentLabel(), end.finishReason(), end.responseHash(), end.responseBytes(),
        end.codeBlocks(), usage.promptTokens(), usage.completionTokens(), usage.cachedTokens(),
        usage.classifierPromptTokens(), usage.classifierCompletionTokens(), usage.latencyMs(),
        usage.provider(), usage.model(), end.promptVersion(), end.guardAction().name(), stepId, organization);
    for (ToolCallRow call : end.toolCalls()) {
      jdbc.update("INSERT INTO llm.assistant_tool_call (id, organization_id, step_id, call_id, tool_name,"
          + " arguments_hash, arguments_bytes) VALUES (?, ?, ?, ?, ?, ?, ?)", UUID.randomUUID(), organization,
          stepId, call.callId(), call.toolName(), call.argumentsHash(), call.argumentsBytes());
    }
  }
}
