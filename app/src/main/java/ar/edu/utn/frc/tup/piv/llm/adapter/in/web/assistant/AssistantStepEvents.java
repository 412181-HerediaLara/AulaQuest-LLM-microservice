package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.assistant;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.LlmErrorCode;
import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ProblemDetailsFactory;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.QuotaExceededException;
import ar.edu.utn.frc.tup.piv.llm.application.service.assistant.AssistantStepService;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ToolCall;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** The server-sent events of {@code /assistant/steps}: names and payloads
 * of {@code step}, {@code text_delta}, {@code tool_call}, {@code usage},
 * {@code end} and {@code error}. */
final class AssistantStepEvents {
  /** Characters sent in one {@code text_delta}. */
  private static final int DELTA_CHARS = 80;
  /** Name and key of a tool call event. */
  private static final String TOOL_CALL = "tool_call";
  /** Event of a failure after the stream opened. */
  static final String ERROR = "error";

  /** Where the events go. */
  private final SseEmitter emitter;

  /** @param emitterParam where the events go */
  AssistantStepEvents(SseEmitter emitterParam) {
    this.emitter = emitterParam;
  }

  /** @param id step id */
  void step(String id) {
    send("step", Map.of(AssistantStepController.STEP_ID, id));
  }

  /** @param id step id
   * @param text a piece of filtered text */
  void text(String id, String text) {
    send("text_delta", Map.of(AssistantStepController.STEP_ID, id, "text", text));
  }

  /** @param id step id
   * @param content text of an answer that was not streamed live */
  void wholeText(String id, String content) {
    for (int from = 0; from < content.length(); from += DELTA_CHARS) {
      text(id, content.substring(from, Math.min(content.length(), from + DELTA_CHARS)));
    }
  }

  /** @param id step id
   * @param call a tool call the caller may run */
  void toolCall(String id, ToolCall call) {
    send(TOOL_CALL, Map.of(AssistantStepController.STEP_ID, id, TOOL_CALL, AssistantStepDtos.Call.of(call),
        "allowed", true));
  }

  /** Usage and end of a step.
   * @param result the final answer */
  void finished(AssistantStepService.Result result) {
    String id = result.stepId();
    var usage = result.usage();
    Map<String, Object> counts = new LinkedHashMap<>();
    counts.put(AssistantStepController.STEP_ID, id);
    counts.put("prompt_tokens", usage.promptTokens());
    counts.put("completion_tokens", usage.completionTokens());
    counts.put("classifier_prompt_tokens", usage.classifierPromptTokens());
    counts.put("classifier_completion_tokens", usage.classifierCompletionTokens());
    counts.put("latency_ms", usage.latencyMs());
    putIfKnown(counts, "provider", usage.provider());
    putIfKnown(counts, "model", usage.model());
    putIfKnown(counts, "cached_tokens", usage.cachedTokens());
    putIfKnown(counts, "credential_scope", usage.credentialScope());
    if (!result.skippedKeys().isEmpty()) {
      counts.put("skipped_keys", result.skippedKeys().stream().map(AssistantStepDtos.SkippedKeyBody::of).toList());
    }
    send("usage", counts);
    Map<String, Object> end = new LinkedHashMap<>();
    end.put(AssistantStepController.STEP_ID, id);
    end.put("finish_reason", result.finishReason());
    end.put("code_fragments", result.codeFragments().stream().map(AssistantStepDtos.Fragment::of).toList());
    putIfKnown(end, "intent_label", result.intentLabel());
    end.put("guard_action", result.guardAction().name());
    send("end", end);
  }

  /** A failure after the stream opened, as ProblemDetail members.
   * @param id step id, or {@code null} before the step started
   * @param failure what went wrong */
  void failed(String id, Throwable failure) {
    ProblemDetail problem = problem(failure);
    Map<String, Object> body = new LinkedHashMap<>();
    if (id != null) {
      body.put(AssistantStepController.STEP_ID, id);
    }
    body.put("type", problem.getType().toString());
    putIfKnown(body, "title", problem.getTitle());
    body.put("status", problem.getStatus());
    putIfKnown(body, "detail", problem.getDetail());
    if (problem.getProperties() != null) {
      problem.getProperties().forEach((key, value) -> putIfKnown(body, key, value));
    }
    // Field of the first version of the event, kept for existing readers.
    body.putIfAbsent(ERROR, failure.getClass().getSimpleName());
    send(ERROR, body);
  }

  private static ProblemDetail problem(Throwable failure) {
    if (failure instanceof QuotaExceededException quota) {
      ProblemDetail problem = ProblemDetailsFactory.build(HttpStatus.TOO_MANY_REQUESTS, quota.getMessage(),
          LlmErrorCode.LLM_QUOTA_EXCEEDED.code(), null);
      problem.setProperty("retry_after", quota.getRetryAfterSeconds());
      return problem;
    }
    if (failure instanceof CodedException coded) {
      return ProblemDetailsFactory.coded(coded, null);
    }
    return ProblemDetailsFactory.build(HttpStatus.INTERNAL_SERVER_ERROR, null,
        LlmErrorCode.INTERNAL_ERROR.code(), null);
  }

  private static void putIfKnown(Map<String, Object> body, String key, Object value) {
    if (value != null) {
      body.put(key, value);
    }
  }

  private void send(String event, Object data) {
    try {
      emitter.send(SseEmitter.event().name(event).data(data, MediaType.APPLICATION_JSON));
    } catch (IOException | IllegalStateException ignored) {
      // The client went away: the step still ends and is recorded.
    }
  }
}
