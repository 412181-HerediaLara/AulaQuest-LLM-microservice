package ar.edu.utn.frc.tup.piv.llm.application.service.assistant;

import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Limits of the assistant endpoint. Per-step caps live here; per-turn caps are applied by the caller.
 * @param assistedDailySteps steps per student and day in ASSISTED
 * @param agentDailySteps steps per student and day in AGENT
 * @param socraticDailySteps steps per student and day when the socratic level is served by this endpoint
 * @param maxOutputTokens output token cap of one step
 * @param stepTimeout time limit of one step
 * @param maxBlockLines lines allowed in one returned code block
 * @param maxContextChars characters kept of each piece of workspace context
 * @param maxRequestChars characters accepted in one request
 * @param maxMessages messages accepted in one request
 * @param maxToolCalls tool calls kept from one answer */
@Component
public record AssistantSettings(
    int assistedDailySteps, int agentDailySteps, int socraticDailySteps, int maxOutputTokens, Duration stepTimeout,
    int maxBlockLines, int maxContextChars, int maxRequestChars, int maxMessages, int maxToolCalls) {

  /** Reads the settings from {@code llm.assistant.*}.
   * @param assistedDailyStepsParam steps per student and day in ASSISTED
   * @param agentDailyStepsParam steps per student and day in AGENT
   * @param socraticDailyStepsParam steps per student and day in SOCRATIC_TUTOR
   * @param maxOutputTokensParam output token cap of one step
   * @param stepTimeoutMs time limit of one step in milliseconds
   * @param maxBlockLinesParam lines allowed in one returned code block
   * @param maxContextCharsParam characters kept of each piece of workspace context
   * @param maxRequestCharsParam characters accepted in one request
   * @param maxMessagesParam messages accepted in one request
   * @param maxToolCallsParam tool calls kept from one answer */
  @org.springframework.beans.factory.annotation.Autowired
  public AssistantSettings(
      @Value("${llm.assistant.daily-steps.assisted:150}") int assistedDailyStepsParam,
      @Value("${llm.assistant.daily-steps.agent:300}") int agentDailyStepsParam,
      @Value("${llm.assistant.daily-steps.socratic:60}") int socraticDailyStepsParam,
      @Value("${llm.assistant.max-output-tokens:1024}") int maxOutputTokensParam,
      @Value("${llm.assistant.step-timeout-ms:60000}") long stepTimeoutMs,
      @Value("${llm.assistant.max-block-lines:30}") int maxBlockLinesParam,
      @Value("${llm.assistant.max-context-chars:40000}") int maxContextCharsParam,
      @Value("${llm.assistant.max-request-chars:200000}") int maxRequestCharsParam,
      @Value("${llm.assistant.max-messages:60}") int maxMessagesParam,
      @Value("${llm.assistant.max-tool-calls:8}") int maxToolCallsParam) {
    this(assistedDailyStepsParam, agentDailyStepsParam, socraticDailyStepsParam, maxOutputTokensParam,
        Duration.ofMillis(stepTimeoutMs), maxBlockLinesParam, maxContextCharsParam, maxRequestCharsParam,
        maxMessagesParam, maxToolCallsParam);
  }
}
