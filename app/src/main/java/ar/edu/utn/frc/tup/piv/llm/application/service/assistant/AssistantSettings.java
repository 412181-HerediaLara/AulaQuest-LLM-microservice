package ar.edu.utn.frc.tup.piv.llm.application.service.assistant;

import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Limits of the assistant endpoint ({@code llm.assistant.*}). Per-step caps live here; per-turn caps are
 * applied by the caller. Defaults apply when a property is absent. */
@SuppressWarnings({"PMD.AtLeastOneConstructor", "PMD.AvoidFieldNameMatchingMethodName", "PMD.CommentSize"})
@Component
public class AssistantSettings {
  /** Steps per student and day in ASSISTED. */
  private int assistedDailySteps;
  /** Steps per student and day in AGENT. */
  private int agentDailySteps;
  /** Steps per student and day when the socratic level is served by this endpoint. */
  private int socraticDailySteps;
  /** Output token cap of one step. */
  private int maxOutputTokens;
  /** Time limit of one step. */
  private Duration stepTimeout;
  /** Lines allowed in one returned code block. */
  private int maxBlockLines;
  /** Characters kept of each piece of workspace context. */
  private int maxContextChars;
  /** Characters accepted in one request. */
  private int maxRequestChars;
  /** Messages accepted in one request. */
  private int maxMessages;
  /** Tool calls kept from one answer. */
  private int maxToolCalls;

  /** @return steps per student and day in ASSISTED */
  public int assistedDailySteps() {
    return assistedDailySteps;
  }

  /** @param value steps per student and day in ASSISTED */
  @Value("${llm.assistant.daily-steps.assisted:150}")
  public void setAssistedDailySteps(int value) {
    this.assistedDailySteps = value;
  }

  /** @return steps per student and day in AGENT */
  public int agentDailySteps() {
    return agentDailySteps;
  }

  /** @param value steps per student and day in AGENT */
  @Value("${llm.assistant.daily-steps.agent:300}")
  public void setAgentDailySteps(int value) {
    this.agentDailySteps = value;
  }

  /** @return steps per student and day in SOCRATIC_TUTOR */
  public int socraticDailySteps() {
    return socraticDailySteps;
  }

  /** @param value steps per student and day in SOCRATIC_TUTOR */
  @Value("${llm.assistant.daily-steps.socratic:60}")
  public void setSocraticDailySteps(int value) {
    this.socraticDailySteps = value;
  }

  /** @return output token cap of one step */
  public int maxOutputTokens() {
    return maxOutputTokens;
  }

  /** @param value output token cap of one step */
  @Value("${llm.assistant.max-output-tokens:1024}")
  public void setMaxOutputTokens(int value) {
    this.maxOutputTokens = value;
  }

  /** @return time limit of one step */
  public Duration stepTimeout() {
    return stepTimeout;
  }

  /** @param millis time limit of one step in milliseconds */
  @Value("${llm.assistant.step-timeout-ms:60000}")
  public void setStepTimeoutMs(long millis) {
    this.stepTimeout = Duration.ofMillis(millis);
  }

  /** @return lines allowed in one returned code block */
  public int maxBlockLines() {
    return maxBlockLines;
  }

  /** @param value lines allowed in one returned code block */
  @Value("${llm.assistant.max-block-lines:30}")
  public void setMaxBlockLines(int value) {
    this.maxBlockLines = value;
  }

  /** @return characters kept of each piece of workspace context */
  public int maxContextChars() {
    return maxContextChars;
  }

  /** @param value characters kept of each piece of workspace context */
  @Value("${llm.assistant.max-context-chars:40000}")
  public void setMaxContextChars(int value) {
    this.maxContextChars = value;
  }

  /** @return characters accepted in one request */
  public int maxRequestChars() {
    return maxRequestChars;
  }

  /** @param value characters accepted in one request */
  @Value("${llm.assistant.max-request-chars:200000}")
  public void setMaxRequestChars(int value) {
    this.maxRequestChars = value;
  }

  /** @return messages accepted in one request */
  public int maxMessages() {
    return maxMessages;
  }

  /** @param value messages accepted in one request */
  @Value("${llm.assistant.max-messages:60}")
  public void setMaxMessages(int value) {
    this.maxMessages = value;
  }

  /** @return tool calls kept from one answer */
  public int maxToolCalls() {
    return maxToolCalls;
  }

  /** @param value tool calls kept from one answer */
  @Value("${llm.assistant.max-tool-calls:8}")
  public void setMaxToolCalls(int value) {
    this.maxToolCalls = value;
  }
}
