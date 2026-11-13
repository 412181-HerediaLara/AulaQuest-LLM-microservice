package ar.edu.utn.frc.tup.piv.llm.application.service.assistant;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.Assistance;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Limits of the assistant endpoint ({@code llm.assistant.*}). Per-step caps live
 * here; per-turn caps are applied by the caller. Defaults apply when a property
 * is absent. ASSISTED and AGENT read their own caps
 * ({@code llm.assistant.levels.<level>.*}); the socratic level keeps the shared
 * ones. A level value that was never set falls back to the shared value. */
@Component
public class AssistantSettings {
  /** Steps per student and day in ASSISTED. */
  private int assistedQuota;
  /** Steps per student and day in AGENT. */
  private int agentQuota;
  /** Steps per student and day when the socratic level is served by this endpoint. */
  private int socraticQuota;
  /** Output token cap of one step. */
  private int outputTokenCap;
  /** Time limit of one step. */
  private Duration stepDeadline;
  /** Lines allowed in one returned code block. */
  private int blockLineCap;
  /** Characters kept of each piece of workspace context. */
  private int contextCharCap;
  /** Characters accepted in one request. */
  private int requestCharCap;
  /** Messages accepted in one request. */
  private int messageCap;
  /** Tool calls kept from one answer. */
  private int toolCallCap;
  /** Own caps of ASSISTED. */
  private final LevelLimits assistedLimits = new LevelLimits();
  /** Own caps of AGENT. */
  private final LevelLimits agentLimits = new LevelLimits();

  // Caps of one step at one level: output tokens, time limit, characters kept
  // of each piece of context, characters and messages accepted in one request
  // and tool calls kept from one answer.
  public record StepCaps(int maxOutputTokens, Duration stepTimeout, int maxContextChars,
      int maxRequestChars, int maxMessages, int maxToolCalls) { }

  /** Starts with the time limit of a step that no property overrode yet. */
  public AssistantSettings() {
    this.stepDeadline = Duration.ofMinutes(1);
  }

  /** @return steps per student and day in ASSISTED */
  public int assistedDailySteps() {
    return assistedQuota;
  }

  /** @param value steps per student and day in ASSISTED */
  @Value("${llm.assistant.daily-steps.assisted:150}")
  public void setAssistedDailySteps(int value) {
    this.assistedQuota = value;
  }

  /** @return steps per student and day in AGENT */
  public int agentDailySteps() {
    return agentQuota;
  }

  /** @param value steps per student and day in AGENT */
  @Value("${llm.assistant.daily-steps.agent:300}")
  public void setAgentDailySteps(int value) {
    this.agentQuota = value;
  }

  /** @return steps per student and day in SOCRATIC_TUTOR */
  public int socraticDailySteps() {
    return socraticQuota;
  }

  /** @param value steps per student and day in SOCRATIC_TUTOR */
  @Value("${llm.assistant.daily-steps.socratic:60}")
  public void setSocraticDailySteps(int value) {
    this.socraticQuota = value;
  }

  /** @return output token cap of one step */
  public int maxOutputTokens() {
    return outputTokenCap;
  }

  /** @param value output token cap of one step */
  @Value("${llm.assistant.max-output-tokens:4096}")
  public void setMaxOutputTokens(int value) {
    this.outputTokenCap = value;
  }

  /** @return time limit of one step */
  public Duration stepTimeout() {
    return stepDeadline;
  }

  /** @param millis time limit of one step in milliseconds */
  @Value("${llm.assistant.step-timeout-ms:60000}")
  public void setStepTimeoutMs(long millis) {
    this.stepDeadline = Duration.ofMillis(millis);
  }

  /** @return lines allowed in one returned code block */
  public int maxBlockLines() {
    return blockLineCap;
  }

  /** @param value lines allowed in one returned code block */
  @Value("${llm.assistant.max-block-lines:30}")
  public void setMaxBlockLines(int value) {
    this.blockLineCap = value;
  }

  /** @return characters kept of each piece of workspace context */
  public int maxContextChars() {
    return contextCharCap;
  }

  /** @param value characters kept of each piece of workspace context */
  @Value("${llm.assistant.max-context-chars:40000}")
  public void setMaxContextChars(int value) {
    this.contextCharCap = value;
  }

  /** @return characters accepted in one request */
  public int maxRequestChars() {
    return requestCharCap;
  }

  /** @param value characters accepted in one request */
  @Value("${llm.assistant.max-request-chars:200000}")
  public void setMaxRequestChars(int value) {
    this.requestCharCap = value;
  }

  /** @return messages accepted in one request */
  public int maxMessages() {
    return messageCap;
  }

  /** @param value messages accepted in one request */
  @Value("${llm.assistant.max-messages:200}")
  public void setMaxMessages(int value) {
    this.messageCap = value;
  }

  /** @return tool calls kept from one answer */
  public int maxToolCalls() {
    return toolCallCap;
  }

  /** @param value tool calls kept from one answer */
  @Value("${llm.assistant.max-tool-calls:8}")
  public void setMaxToolCalls(int value) {
    this.toolCallCap = value;
  }

  /** @param level level of the step
   * @return the caps of one step at that level */
  public StepCaps caps(Assistance level) {
    StepCaps shared = new StepCaps(outputTokenCap, stepDeadline, contextCharCap, requestCharCap, messageCap,
        toolCallCap);
    return switch (level) {
      case ASSISTED -> assistedLimits.resolve(shared);
      case AGENT -> agentLimits.resolve(shared);
      case SOCRATIC_TUTOR -> shared;
    };
  }

  /** @param value output token cap of one ASSISTED step */
  @Value("${llm.assistant.levels.assisted.max-output-tokens:${LLM_ASSISTANT_MAX_OUTPUT_TOKENS:4096}}")
  public void setAssistedMaxOutputTokens(int value) {
    assistedLimits.outputTokens = value;
  }

  /** @param millis time limit of one ASSISTED step in milliseconds */
  @Value("${llm.assistant.levels.assisted.step-timeout-ms:${LLM_ASSISTANT_STEP_TIMEOUT_MS:60000}}")
  public void setAssistedStepTimeoutMs(long millis) {
    assistedLimits.timeout = Duration.ofMillis(millis);
  }

  /** @param value characters kept of each piece of context in ASSISTED */
  @Value("${llm.assistant.levels.assisted.max-context-chars:${LLM_ASSISTANT_MAX_CONTEXT_CHARS:60000}}")
  public void setAssistedMaxContextChars(int value) {
    assistedLimits.contextChars = value;
  }

  /** @param value characters accepted in one ASSISTED request */
  @Value("${llm.assistant.levels.assisted.max-request-chars:${LLM_ASSISTANT_MAX_REQUEST_CHARS:300000}}")
  public void setAssistedMaxRequestChars(int value) {
    assistedLimits.requestChars = value;
  }

  /** @param value messages accepted in one ASSISTED request */
  @Value("${llm.assistant.levels.assisted.max-messages:${LLM_ASSISTANT_MAX_MESSAGES:200}}")
  public void setAssistedMaxMessages(int value) {
    assistedLimits.messages = value;
  }

  /** @param value tool calls kept from one ASSISTED answer */
  @Value("${llm.assistant.levels.assisted.max-tool-calls:${LLM_ASSISTANT_MAX_TOOL_CALLS:8}}")
  public void setAssistedMaxToolCalls(int value) {
    assistedLimits.toolCalls = value;
  }

  /** @param value output token cap of one AGENT step */
  @Value("${llm.assistant.levels.agent.max-output-tokens:${LLM_ASSISTANT_MAX_OUTPUT_TOKENS:4096}}")
  public void setAgentMaxOutputTokens(int value) {
    agentLimits.outputTokens = value;
  }

  /** @param millis time limit of one AGENT step in milliseconds */
  @Value("${llm.assistant.levels.agent.step-timeout-ms:${LLM_ASSISTANT_STEP_TIMEOUT_MS:90000}}")
  public void setAgentStepTimeoutMs(long millis) {
    agentLimits.timeout = Duration.ofMillis(millis);
  }

  /** @param value characters kept of each piece of context in AGENT */
  @Value("${llm.assistant.levels.agent.max-context-chars:${LLM_ASSISTANT_MAX_CONTEXT_CHARS:120000}}")
  public void setAgentMaxContextChars(int value) {
    agentLimits.contextChars = value;
  }

  /** @param value characters accepted in one AGENT request */
  @Value("${llm.assistant.levels.agent.max-request-chars:${LLM_ASSISTANT_MAX_REQUEST_CHARS:600000}}")
  public void setAgentMaxRequestChars(int value) {
    agentLimits.requestChars = value;
  }

  /** @param value messages accepted in one AGENT request */
  @Value("${llm.assistant.levels.agent.max-messages:${LLM_ASSISTANT_MAX_MESSAGES:200}}")
  public void setAgentMaxMessages(int value) {
    agentLimits.messages = value;
  }

  /** @param value tool calls kept from one AGENT answer */
  @Value("${llm.assistant.levels.agent.max-tool-calls:${LLM_ASSISTANT_MAX_TOOL_CALLS:12}}")
  public void setAgentMaxToolCalls(int value) {
    agentLimits.toolCalls = value;
  }

  /** Caps a level sets for itself; {@code null} keeps the shared value. */
  private static final class LevelLimits {
    /** Output token cap. */
    private Integer outputTokens;
    /** Time limit. */
    private Duration timeout;
    /** Characters kept of each piece of context. */
    private Integer contextChars;
    /** Characters accepted in one request. */
    private Integer requestChars;
    /** Messages accepted in one request. */
    private Integer messages;
    /** Tool calls kept from one answer. */
    private Integer toolCalls;

    private StepCaps resolve(StepCaps shared) {
      return new StepCaps(or(outputTokens, shared.maxOutputTokens()),
          timeout == null ? shared.stepTimeout() : timeout, or(contextChars, shared.maxContextChars()),
          or(requestChars, shared.maxRequestChars()), or(messages, shared.maxMessages()),
          or(toolCalls, shared.maxToolCalls()));
    }

    private static int or(Integer own, int shared) {
      return own == null ? shared : own;
    }
  }
}
