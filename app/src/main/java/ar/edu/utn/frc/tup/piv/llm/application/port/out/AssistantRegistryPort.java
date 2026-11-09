package ar.edu.utn.frc.tup.piv.llm.application.port.out;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.Assistance;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Persistence of the assistant: the daily quota per student and level, and the registry of turns, steps and
 * tool calls. The registry holds hashes and sizes, never the text of a prompt, an answer or a tool argument. */
@SuppressWarnings("PMD.CommentSize")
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
   * @param requestBytes size of the request in bytes */
  record StepStart(UUID stepId, UUID idempotencyKey, String requestHash, int requestBytes) { }

  /** One tool call, by hash.
   * @param callId id given by the model
   * @param toolName tool name
   * @param argumentsHash hash of the arguments
   * @param argumentsBytes size of the arguments */
  record ToolCallRow(String callId, String toolName, String argumentsHash, int argumentsBytes) { }

  /** How a step ended.
   * @param status COMPLETED, CANCELLED or FAILED
   * @param intentLabel intent label of the request
   * @param finishReason finish reason of the answer
   * @param responseHash hash of the answer text
   * @param responseBytes size of the answer text
   * @param codeBlocks code blocks handed to the student
   * @param usage tokens, latency and model
   * @param promptVersion prompt version used
   * @param toolCalls tool calls the answer asked for */
  record StepEnd(String status, String intentLabel, String finishReason, String responseHash, int responseBytes,
      int codeBlocks, Usage usage, String promptVersion, List<ToolCallRow> toolCalls) { }

  /** Usage of a step.
   * @param promptTokens input tokens, or {@code null}
   * @param completionTokens output tokens, or {@code null}
   * @param cachedTokens input tokens served from the prompt cache, or {@code null}
   * @param latencyMs elapsed time
   * @param provider provider key
   * @param model model id */
  record Usage(Integer promptTokens, Integer completionTokens, Integer cachedTokens, long latencyMs,
      String provider, String model) { }

  /** Adds one step to the daily counter if the cap allows it, atomically.
   * @param learnerId student
   * @param assistance level
   * @param day usage day
   * @param cap maximum steps per day
   * @return {@code true} when the step was counted; {@code false} when the cap was reached */
  boolean tryConsume(UUID learnerId, Assistance assistance, LocalDate day, int cap);

  /** Gives back a step counted by {@link #tryConsume} that did not run.
   * @param learnerId student
   * @param assistance level
   * @param day usage day */
  void release(UUID learnerId, Assistance assistance, LocalDate day);

  /** @param owner owner of the turn
   * @param startsNewTurn whether the request begins a turn; otherwise it continues the latest one
   * @return the turn the step belongs to */
  UUID turnFor(TurnOwner owner, boolean startsNewTurn);

  /** Records that a step started.
   * @param turnId turn of the step
   * @param start step data */
  void stepStarted(UUID turnId, StepStart start);

  /** Records how a step ended.
   * @param stepId step
   * @param end outcome */
  void stepEnded(UUID stepId, StepEnd end);
}
