package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AssistantRegistryPort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.VerificationIdempotencyPort;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.Assistance;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CodeFragments;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.GuardAction;
import ar.edu.utn.frc.tup.piv.llm.support.TestOrganization;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** V225 and {@code JdbcAssistantRegistry} against the real PostgreSQL with every Flyway migration. */
class AssistantRegistryIT extends AbstractIntegrationIT {
  private static final LocalDate DAY = LocalDate.of(2026, 11, 9);

  @Autowired
  private AssistantRegistryPort registry;

  @Autowired
  private VerificationIdempotencyPort idempotency;

  private AssistantRegistryPort.TurnOwner owner(UUID attempt, UUID learner, Assistance level) {
    return new AssistantRegistryPort.TurnOwner(attempt, learner, UUID.randomUUID(), level);
  }

  @Test
  void theDailyQuotaIsCountedAtomicallyPerLearnerAndLevelAndCanBeGivenBack() {
    UUID learner = UUID.randomUUID();
    for (int step = 0; step < 3; step++) {
      assertThat(registry.tryConsume(learner, Assistance.ASSISTED, DAY, 3)).isTrue();
    }
    assertThat(registry.tryConsume(learner, Assistance.ASSISTED, DAY, 3)).isFalse();
    assertThat(registry.tryConsume(learner, Assistance.AGENT, DAY, 3)).isTrue();
    assertThat(registry.tryConsume(learner, Assistance.ASSISTED, DAY.plusDays(1), 3)).isTrue();

    registry.release(learner, Assistance.ASSISTED, DAY);

    assertThat(registry.tryConsume(learner, Assistance.ASSISTED, DAY, 3)).isTrue();
    assertThat(jdbc.queryForObject("select steps from llm.assistant_usage_daily where learner_id = ?"
        + " and assistance = 'ASSISTED' and usage_day = ? and organization_id = ?", Integer.class, learner, DAY,
        TestOrganization.ID)).isEqualTo(3);
  }

  @Test
  void aTurnIsReusedByFollowUpStepsAndANewMessageStartsAnotherOne() {
    var owner = owner(UUID.randomUUID(), UUID.randomUUID(), Assistance.AGENT);
    UUID first = registry.turnFor(owner, true);

    assertThat(registry.turnFor(owner, false)).isEqualTo(first);
    assertThat(registry.turnFor(owner, true)).isNotEqualTo(first);
    assertThat(registry.turnFor(owner(UUID.randomUUID(), owner.learnerId(), Assistance.AGENT), false))
        .isNotEqualTo(first);
    assertThat(jdbc.queryForObject("select organization_id from llm.assistant_turn where id = ?", UUID.class, first))
        .isEqualTo(TestOrganization.ID);
  }

  @Test
  void onlyATurnWhoseLastStepAskedForToolCallsIsOpenForAContinuation() {
    var owner = owner(UUID.randomUUID(), UUID.randomUUID(), Assistance.AGENT);
    assertThat(registry.continuesOpenTurn(owner)).isFalse();

    UUID turn = registry.turnFor(owner, true);
    assertThat(registry.continuesOpenTurn(owner)).isFalse();

    UUID step = UUID.randomUUID();
    String hash = CodeFragments.hash("open").substring(CodeFragments.PREFIX.length());
    registry.stepStarted(turn, new AssistantRegistryPort.StepStart(step, UUID.randomUUID(), hash, 10));
    assertThat(registry.continuesOpenTurn(owner)).isFalse();

    registry.stepEnded(step, new AssistantRegistryPort.StepEnd("COMPLETED", "other", "tool_calls",
        CodeFragments.hash(""), 0, 0, new AssistantRegistryPort.Usage(0, 0, null, 1L, null, null), null,
        List.of(), GuardAction.NONE));
    assertThat(registry.continuesOpenTurn(owner)).isTrue();
    assertThat(registry.continuesOpenTurn(owner(owner.attemptId(), UUID.randomUUID(), Assistance.AGENT))).isFalse();

    UUID next = UUID.randomUUID();
    registry.stepStarted(turn, new AssistantRegistryPort.StepStart(next, UUID.randomUUID(), hash, 10));
    registry.stepEnded(next, ended("COMPLETED"));
    assertThat(registry.continuesOpenTurn(owner)).isFalse();
  }

  @Test
  void aStepIsRecordedWithHashesSizesAndItsToolCalls() {
    UUID turn = registry.turnFor(owner(UUID.randomUUID(), UUID.randomUUID(), Assistance.AGENT), true);
    UUID step = UUID.randomUUID();
    UUID key = UUID.randomUUID();
    String requestHash = CodeFragments.hash("request").substring(CodeFragments.PREFIX.length());

    registry.stepStarted(turn, new AssistantRegistryPort.StepStart(step, key, requestHash, 120));
    assertThat(jdbc.queryForObject("select status from llm.assistant_step where id = ?", String.class, step))
        .isEqualTo("RUNNING");

    registry.stepEnded(step, new AssistantRegistryPort.StepEnd("COMPLETED", "asks_debug", "tool_calls",
        CodeFragments.hash("answer"), 6, 1,
        new AssistantRegistryPort.Usage(11, 7, 9, 250L, "anthropic", "claude"), "agent-v1",
        List.of(new AssistantRegistryPort.ToolCallRow("call_1", "apply_patch", CodeFragments.hash("{}"), 2)),
        GuardAction.TRIMMED));

    var row = jdbc.queryForMap("select * from llm.assistant_step where id = ?", step);
    assertThat(row.get("status")).isEqualTo("COMPLETED");
    assertThat(row.get("intent_label")).isEqualTo("asks_debug");
    assertThat(row.get("response_hash")).isEqualTo(CodeFragments.hash("answer"));
    assertThat(row.get("prompt_tokens")).isEqualTo(11);
    assertThat(row.get("cached_tokens")).isEqualTo(9);
    assertThat(row.get("guard_action")).isEqualTo("TRIMMED");
    assertThat(row.get("organization_id")).isEqualTo(TestOrganization.ID);
    assertThat(jdbc.queryForObject("select count(*) from llm.assistant_tool_call where step_id = ?"
        + " and tool_name = 'apply_patch' and organization_id = ?", Integer.class, step, TestOrganization.ID))
        .isEqualTo(1);
  }

  private static AssistantRegistryPort.StepEnd ended(String status) {
    return new AssistantRegistryPort.StepEnd(status, "other", "FAILED".equals(status) ? "error" : "stop",
        CodeFragments.hash(""), 0, 0, new AssistantRegistryPort.Usage(0, 0, null, 1L, null, null), null,
        List.of(), GuardAction.NONE);
  }

  @Test
  void aRetriedStepDoesNotKeepTheGuardActionOfTheFailedTry() {
    var owner = owner(UUID.randomUUID(), UUID.randomUUID(), Assistance.ASSISTED);
    UUID key = UUID.randomUUID();
    String hash = CodeFragments.hash("guard").substring(CodeFragments.PREFIX.length());
    UUID failed = UUID.randomUUID();
    registry.startStep(owner, true, new AssistantRegistryPort.StepStart(failed, key, hash, 10));
    registry.stepEnded(failed, new AssistantRegistryPort.StepEnd("FAILED", "other", "error",
        CodeFragments.hash(""), 0, 0, new AssistantRegistryPort.Usage(0, 0, null, 1L, null, null), null,
        List.of(), GuardAction.SOLUTION_HIDDEN));
    assertThat(jdbc.queryForObject("select guard_action from llm.assistant_step where id = ?", String.class,
        failed)).isEqualTo("SOLUTION_HIDDEN");

    UUID retried = UUID.randomUUID();
    registry.startStep(owner, true, new AssistantRegistryPort.StepStart(retried, key, hash, 12));

    assertThat(jdbc.queryForObject("select guard_action from llm.assistant_step where id = ?", String.class,
        retried)).isNull();
  }

  @Test
  void aKeyStillRunningCompletedOrCancelledCannotStartAnotherStep() {
    var owner = owner(UUID.randomUUID(), UUID.randomUUID(), Assistance.ASSISTED);
    String hash = CodeFragments.hash("x").substring(CodeFragments.PREFIX.length());
    for (String status : List.of("RUNNING", "COMPLETED", "CANCELLED")) {
      UUID key = UUID.randomUUID();
      UUID step = UUID.randomUUID();
      registry.startStep(owner, true, new AssistantRegistryPort.StepStart(step, key, hash, 1));
      if (!"RUNNING".equals(status)) {
        registry.stepEnded(step, ended(status));
      }
      long turns = jdbc.queryForObject("select count(*) from llm.assistant_turn where organization_id = ?",
          Long.class, TestOrganization.ID);

      assertThatThrownBy(() -> registry.startStep(owner, true,
          new AssistantRegistryPort.StepStart(UUID.randomUUID(), key, hash, 1)))
          .isInstanceOf(CodedException.class)
          .extracting(failure -> ((CodedException) failure).code()).isEqualTo("LLM_REQUEST_IN_PROGRESS");
      // The refused step leaves no turn behind: turn and step share one transaction.
      assertThat(jdbc.queryForObject("select count(*) from llm.assistant_turn where organization_id = ?",
          Long.class, TestOrganization.ID)).isEqualTo(turns);
      assertThat(jdbc.queryForObject("select status from llm.assistant_step where id = ?", String.class, step))
          .isEqualTo(status);
    }
  }

  @Test
  void aStepThatFailedIsRetriedWithTheSameKeyAndEndsCompleted() {
    var owner = owner(UUID.randomUUID(), UUID.randomUUID(), Assistance.ASSISTED);
    var actor = new CallerIdentity("practical-challenge-service", owner.learnerId(), "req-retry", null);
    UUID key = UUID.randomUUID();
    String hash = CodeFragments.hash("retry").substring(CodeFragments.PREFIX.length());

    // First try: the key is reserved, the step starts and the provider fails (503).
    assertThat(idempotency.replay("assistant.step", actor, key, hash)).isEmpty();
    UUID failed = UUID.randomUUID();
    registry.startStep(owner, true, new AssistantRegistryPort.StepStart(failed, key, hash, 10));
    registry.stepEnded(failed, ended("FAILED"));
    idempotency.release("assistant.step", actor, key);

    // Retry with the same key: it runs again on the same row and completes.
    assertThat(idempotency.replay("assistant.step", actor, key, hash)).isEmpty();
    UUID retried = UUID.randomUUID();
    registry.startStep(owner, true, new AssistantRegistryPort.StepStart(retried, key, hash, 12));
    assertThat(jdbc.queryForObject("select status from llm.assistant_step where id = ?", String.class, retried))
        .isEqualTo("RUNNING");
    registry.stepEnded(retried, ended("COMPLETED"));
    idempotency.complete("assistant.step", actor, key, retried,
        new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode().put("step_id", "s"));

    var row = jdbc.queryForMap("select id, status, finish_reason, request_bytes from llm.assistant_step"
        + " where organization_id = ? and idempotency_key = ?", TestOrganization.ID, key);
    assertThat(row.get("id")).isEqualTo(retried);
    assertThat(row.get("status")).isEqualTo("COMPLETED");
    assertThat(row.get("finish_reason")).isEqualTo("stop");
    assertThat(row.get("request_bytes")).isEqualTo(12);
    assertThat(idempotency.replay("assistant.step", actor, key, hash)).isPresent();
  }

  @Test
  void theAiCallLogAcceptsTheAssistantDomainAndTheTablesHaveNoOrganizationDefault() {
    String constraint = jdbc.queryForObject("select pg_get_constraintdef(oid) from pg_constraint"
        + " where conname = 'ai_call_log_domain_check'", String.class);
    assertThat(constraint).contains("'assistant'");
    for (String table : List.of("assistant_usage_daily", "assistant_turn", "assistant_step", "assistant_tool_call")) {
      assertThat(jdbc.queryForObject("select is_nullable || '/' || coalesce(column_default, 'none')"
          + " from information_schema.columns where table_schema = 'llm' and table_name = ?"
          + " and column_name = 'organization_id'", String.class, table)).isEqualTo("NO/none");
    }
  }
}
