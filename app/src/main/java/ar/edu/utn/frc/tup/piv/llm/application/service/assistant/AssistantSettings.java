package ar.edu.utn.frc.tup.piv.llm.application.service.assistant;

import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Limits of the assistant endpoint ({@code llm.assistant.*}). Per-step caps live
 * here; per-turn caps are applied by the caller. Defaults apply when a property
 * is absent. */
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
  @Value("${llm.assistant.max-output-tokens:1024}")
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
  @Value("${llm.assistant.max-messages:60}")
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
}
