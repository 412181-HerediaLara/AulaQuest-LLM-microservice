package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.Assistance;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.GuardAction;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Persistence of the assistant: the daily quota per student and level, and
 * the registry of turns, steps and tool calls. The registry holds hashes and
 * sizes, never the text of a prompt, an answer or a tool argument. */
public interface AssistantRegistryPort {
  /** Who a turn belongs to.
   * @param attemptId attempt of the student
   * @param learnerId student
   * @param courseCohortId course, may be {@code null}
   * @param assistance level of the turn */
  record TurnOwner(UUID attemptId, UUID learnerId, UUID courseCohortId, Assistance assistance) { }

  /** What is stored when a step starts.
   * @param stepId identity of the step
   * @param idempotencyKey key of the request
   * @param requestHash hash of the request
   * @param requestBytes UTF-8 size of the request, tool results included */
  record StepStart(UUID stepId, UUID idempotencyKey, String requestHash, int requestBytes) { }

  /** One tool call, by hash.
   * @param callId id given by the model
   * @param toolName tool name
   * @param argumentsHash hash of the arguments
   * @param argumentsBytes size of the arguments */
  record ToolCallRow(String callId, String toolName, String argumentsHash, int argumentsBytes) { }

  // How a step ended: COMPLETED, CANCELLED or FAILED; intent label of the
  // request; finish reason of the answer; hash and size of the answer text;
  // code blocks handed to the student; tokens, latency and model; prompt
  // version used; the tool calls the answer asked for; and what the output
  // filter did with the answer.
  record StepEnd(String status, String intentLabel, String finishReason, String responseHash,
      int responseBytes, int codeBlocks, Usage usage, String promptVersion, List<ToolCallRow> toolCalls,
      GuardAction guardAction) { }

  // Usage of a step: input, output and prompt-cache tokens (each null when
  // unknown), elapsed time, provider key and model id.
  record Usage(Integer promptTokens, Integer completionTokens, Integer cachedTokens, long latencyMs,
      String provider, String model, Integer classifierPromptTokens, Integer classifierCompletionTokens) {
    // Compatibility constructor without the classifier tokens.
    /** @param promptTokensParam input tokens, or {@code null} when unknown
     * @param completionTokensParam output tokens, or {@code null} if unknown
     * @param cachedTokensParam prompt-cache tokens, or {@code null} if unknown
     * @param latencyMsParam elapsed time
     * @param providerParam provider key
     * @param modelParam model id */
    public Usage(Integer promptTokensParam, Integer completionTokensParam, Integer cachedTokensParam,
        long latencyMsParam, String providerParam, String modelParam) {
      this(promptTokensParam, completionTokensParam, cachedTokensParam, latencyMsParam, providerParam, modelParam,
          0, 0);
    }
  }

  /** Adds one step to the daily counter if the cap allows it, atomically.
   * @param learnerId student
   * @param assistance level
   * @param day usage day
   * @param cap maximum steps per day
   * @return {@code true} when counted; {@code false} at the cap */
  boolean tryConsume(UUID learnerId, Assistance assistance, LocalDate day, int cap);

  /** Gives back a step counted by {@link #tryConsume} that gave nothing.
   * @param learnerId student
   * @param assistance level
   * @param day usage day */
  void release(UUID learnerId, Assistance assistance, LocalDate day);

  /** Tokens an attempt spent at a level: the model and the classifier of every
   * step, in any state.
   * @param attemptId attempt
   * @param assistance level
   * @return the sum, 0 when there is no step */
  long usedTokens(UUID attemptId, Assistance assistance);

  /** Whether a request that arrives with a tool result really continues a
   * turn: the latest recent turn of the owner must exist and its last step
   * must have ended asking for tool calls. The client's own message roles do
   * not prove it.
   * @param owner owner of the turn
   * @return {@code true} when there is an open turn waiting for tool results */
  boolean continuesOpenTurn(TurnOwner owner);

  /** @param owner owner of the turn
   * @param startsNewTurn whether it begins a turn or continues the latest one
   * @return the turn the step belongs to */
  UUID turnFor(TurnOwner owner, boolean startsNewTurn);

  /** Records that a step started. A key whose step FAILED is reused; any
   * other step of the same key is a conflict.
   * @param turnId turn of the step
   * @param start step data */
  void stepStarted(UUID turnId, StepStart start);

  /** Finds or opens the turn and records the step, in one transaction.
   * @param owner owner of the turn
   * @param startsNewTurn whether it begins a turn or continues the latest one
   * @param start step data */
  default void startStep(TurnOwner owner, boolean startsNewTurn, StepStart start) {
    stepStarted(turnFor(owner, startsNewTurn), start);
  }

  /** Records how a step ended.
   * @param stepId step
   * @param end outcome */
  void stepEnded(UUID stepId, StepEnd end);
}
